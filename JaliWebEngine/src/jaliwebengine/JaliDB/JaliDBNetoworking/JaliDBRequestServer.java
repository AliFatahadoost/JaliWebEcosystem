package jaliwebengine.JaliDB.JaliDBNetoworking;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

import java.net.InetSocketAddress;
import java.net.SocketException;

import java.nio.charset.StandardCharsets;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;


public class JaliDBRequestServer implements AutoCloseable {

    private final SSLContext sslContext;

    private final int port;
    private final int maxConnections;
    private final int maxMessageBytes;
    private final int handshakeTimeoutMillis;
    private final int readTimeoutMillis;

    private final Authenticator authenticator;
    private final QueryHandler queryHandler;

    private final Semaphore connectionLimiter;

    private final ThreadPoolExecutor workerPool;

    private final Set<SSLSocket> activeConnections =
            Collections.newSetFromMap(
                    new ConcurrentHashMap<SSLSocket, Boolean>()
            );

    private volatile SSLServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile boolean running = false;


    /*
     * Responsible for verifying client credentials.
     *
     * Implement this using secure password-hash verification.
     * Never store plaintext passwords.
     */
    public interface Authenticator {

        boolean authenticate(
                String username,
                char[] password
        ) throws Exception;
    }


    /*
     * Responsible for executing authenticated database queries.
     *
     * Later, this will connect to the same runQuery mechanism
     * used by embedded JaliDB applications.
     */
    public interface QueryHandler {

        String runQuery(String query) throws Exception;
    }


    public JaliDBRequestServer(
            SSLContext sslContext,
            int port,
            int maxConnections,
            int workerThreads,
            int queueCapacity,
            int maxMessageBytes,
            int handshakeTimeoutMillis,
            int readTimeoutMillis,
            Authenticator authenticator,
            QueryHandler queryHandler
    ) {

        if (sslContext == null) {
            throw new IllegalArgumentException(
                    "SSLContext cannot be null."
            );
        }

        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(
                    "Invalid server port."
            );
        }

        if (maxConnections < 1 ||
                workerThreads < 1 ||
                queueCapacity < 1) {

            throw new IllegalArgumentException(
                    "Connection and thread limits must be positive."
            );
        }

        if (maxMessageBytes < 1 ||
                handshakeTimeoutMillis < 1 ||
                readTimeoutMillis < 1) {

            throw new IllegalArgumentException(
                    "Message and timeout limits must be positive."
            );
        }

        if (authenticator == null || queryHandler == null) {
            throw new IllegalArgumentException(
                    "Authenticator and QueryHandler cannot be null."
            );
        }

        this.sslContext = sslContext;

        this.port = port;
        this.maxConnections = maxConnections;
        this.maxMessageBytes = maxMessageBytes;
        this.handshakeTimeoutMillis = handshakeTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;

        this.authenticator = authenticator;
        this.queryHandler = queryHandler;

        this.connectionLimiter =
                new Semaphore(maxConnections);

        this.workerPool = new ThreadPoolExecutor(
                workerThreads,
                workerThreads,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                createThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy()
        );
    }


    /*
     * Starts the TLS server.
     */
    public synchronized void start() throws IOException {

        if (running) {
            throw new IllegalStateException(
                    "JaliDB server is already running."
            );
        }

        SSLServerSocket socket =
                (SSLServerSocket) sslContext
                        .getServerSocketFactory()
                        .createServerSocket();

        try {

            socket.setReuseAddress(true);

            socket.setEnabledProtocols(
                    getSecureProtocols(socket.getSupportedProtocols())
            );

            socket.bind(
                    new InetSocketAddress(port),
                    maxConnections
            );

            this.serverSocket = socket;
            this.running = true;

            this.acceptThread = new Thread(
                    this::acceptConnections,
                    "JaliDB-Accept-Thread"
            );

            this.acceptThread.start();

        } catch (IOException | RuntimeException e) {

            socket.close();

            this.serverSocket = null;
            this.running = false;

            throw e;
        }
    }


    /*
     * Enables TLS 1.3 and TLS 1.2 only.
     */
    private String[] getSecureProtocols(String[] supported) {

        boolean tls13 = false;
        boolean tls12 = false;

        for (String protocol : supported) {

            if (protocol.equals("TLSv1.3")) {
                tls13 = true;
            }

            if (protocol.equals("TLSv1.2")) {
                tls12 = true;
            }
        }

        if (tls13) {
            return new String[]{"TLSv1.3", "TLSv1.2"};
        }

        if (tls12) {
            return new String[]{"TLSv1.2"};
        }

        throw new IllegalStateException(
                "This Java installation does not support TLS 1.2 or TLS 1.3."
        );
    }


    /*
     * Accepts incoming connections.
     */
    private void acceptConnections() {

        while (running) {

            SSLSocket client = null;
            boolean permitAcquired = false;

            try {

                client = (SSLSocket) serverSocket.accept();

                if (!connectionLimiter.tryAcquire()) {
                    client.close();
                    continue;
                }

                permitAcquired = true;

                client.setSoTimeout(handshakeTimeoutMillis);
                client.setTcpNoDelay(true);

                final SSLSocket acceptedClient = client;

                workerPool.execute(() -> {

                    try {
                        handleConnection(acceptedClient);

                    } finally {

                        activeConnections.remove(acceptedClient);

                        connectionLimiter.release();
                    }
                });

                activeConnections.add(client);

                permitAcquired = false;

            } catch (SocketException e) {

                if (client != null) {
                    closeQuietly(client);
                }

                if (permitAcquired) {
                    connectionLimiter.release();
                }

                if (running) {
                    // Unexpected socket failure.
                    // The accept loop will continue.
                }

            } catch (IOException | RuntimeException e) {

                if (client != null) {
                    closeQuietly(client);
                }

                if (permitAcquired) {
                    connectionLimiter.release();
                }
            }
        }
    }


    /*
     * Handles one authenticated client session.
     *
     * Protocol:
     *
     * 1. Client sends username.
     * 2. Client sends password.
     * 3. Server responds AUTH_OK or AUTH_FAILED.
     * 4. Client sends queries.
     * 5. Server responds with query results.
     *
     * Every message is length-prefixed.
     */
    private void handleConnection(SSLSocket client) {

        try (SSLSocket socket = client) {

            socket.startHandshake();

            socket.setSoTimeout(readTimeoutMillis);

            DataInputStream input =
                    new DataInputStream(socket.getInputStream());

            DataOutputStream output =
                    new DataOutputStream(socket.getOutputStream());


            // Authentication

            String username = readMessage(input);

            String passwordText = readMessage(input);

            char[] password = passwordText.toCharArray();

            boolean authenticated;

            try {

                authenticated =
                        authenticator.authenticate(username, password);

            } finally {

                java.util.Arrays.fill(password, '\0');
            }


            if (!authenticated) {

                writeMessage(output, "AUTH_FAILED");

                return;
            }

            writeMessage(output, "AUTH_OK");


            // Query processing

            while (running && !socket.isClosed()) {

                String query;

                try {

                    query = readMessage(input);

                } catch (EOFException e) {

                    break;
                }


                if (query.isBlank()) {

                    writeMessage(
                            output,
                            "ERROR: Query cannot be empty."
                    );

                    continue;
                }


                try {

                    String result = queryHandler.runQuery(query);

                    if (result == null) {
                        result = "";
                    }

                    writeMessage(output, result);

                } catch (Exception e) {

                    // Do not expose internal database exceptions
                    // or stack traces to network clients.

                    writeMessage(
                            output,
                            "ERROR: Query execution failed."
                    );
                }
            }

        } catch (Exception e) {

            // Connection errors are isolated to this client.
            // Do not expose passwords or internal details.
        }
    }


    /*
     * Reads one length-prefixed UTF-8 message.
     */
    private String readMessage(
            DataInputStream input
    ) throws IOException {

        int length = input.readInt();

        if (length < 1 || length > maxMessageBytes) {

            throw new IOException(
                    "Invalid network message size."
            );
        }

        byte[] data = new byte[length];

        input.readFully(data);

        return new String(data, StandardCharsets.UTF_8);
    }


    /*
     * Writes one length-prefixed UTF-8 message.
     */
    private void writeMessage(
            DataOutputStream output,
            String message
    ) throws IOException {

        byte[] data =
                message.getBytes(StandardCharsets.UTF_8);

        if (data.length > maxMessageBytes) {

            throw new IOException(
                    "Response exceeds maximum message size."
            );
        }

        output.writeInt(data.length);
        output.write(data);

        output.flush();
    }


    /*
     * Creates named worker threads.
     */
    private ThreadFactory createThreadFactory() {

        AtomicInteger threadNumber = new AtomicInteger(1);

        return runnable -> {

            Thread thread = new Thread(
                    runnable,
                    "JaliDB-Network-Worker-" +
                            threadNumber.getAndIncrement()
            );

            thread.setDaemon(false);

            return thread;
        };
    }


    private void closeQuietly(SSLSocket socket) {

        try {
            socket.close();

        } catch (IOException ignored) {
        }
    }


    /*
     * Returns whether the server is running.
     */
    public boolean isRunning() {
        return running;
    }


    /*
     * Returns the configured port.
     */
    public int getPort() {
        return port;
    }


    /*
     * Returns the number of currently active connections.
     */
    public int getActiveConnectionCount() {
        return activeConnections.size();
    }


    /*
     * Stops the server and closes active connections.
     */
    @Override
    public synchronized void close() {

        running = false;

        if (serverSocket != null) {

            try {
                serverSocket.close();

            } catch (IOException ignored) {
            }

            serverSocket = null;
        }

        for (SSLSocket socket : activeConnections) {
            closeQuietly(socket);
        }

        activeConnections.clear();

        workerPool.shutdownNow();

        if (acceptThread != null) {

            try {
                acceptThread.join(3000);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
            }

            acceptThread = null;
        }
    }
}