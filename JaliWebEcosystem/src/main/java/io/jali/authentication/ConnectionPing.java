package io.jali.authentication;

import io.jali.core.Core;
import io.jali.http.HTTP;
import org.java_websocket.WebSocket;
import org.java_websocket.WebSocketAdapter;
import org.java_websocket.WebSocketImpl;
import org.java_websocket.WebSocketServerFactory;
import org.java_websocket.drafts.Draft;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.exceptions.InvalidHandshakeException;
import org.java_websocket.framing.CloseFrame;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.Handshakedata;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.DefaultWebSocketServerFactory;
import org.java_websocket.server.WebSocketServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Serves a single authenticated WebSocket round trip for the loopback Workbench. */
public final class ConnectionPing implements Core.Subsystem {
    static final String DISCOVERY_ROUTE = "/api/auth/connection/websocket";
    private static final String SOCKET_PATH = "/jali-connection";
    private static final String PORT_PROPERTY = "connection.websocket.port";
    private static final int DEFAULT_PORT = 9091;
    private static final int MAX_CONNECTIONS = 24;
    private static final long CONNECTION_LIFETIME = TimeUnit.SECONDS.toNanos(8);
    private static final List<String> PANEL_HOSTS = List.of("127.0.0.1", "localhost", "[::1]");
    private static final Pattern PING = Pattern.compile("ping:[A-Za-z0-9_-]{8,48}");
    private static final Logger LOGGER = Logger.getLogger(ConnectionPing.class.getName());

    private final Authentication authentication;
    private volatile PingServer server;
    private HTTP http;
    private int panelPort;

    public ConnectionPing(Authentication authentication) {
        this.authentication = authentication;
    }

    @Override
    public synchronized void start(Core core) {
        panelPort = core.configuration().getPanelInt("port", 9090);
        http = core.http();
        http.get(DISCOVERY_ROUTE, this::discovery);

        int port = core.configuration().getPanelInt(PORT_PROPERTY, DEFAULT_PORT);
        if (port == 0) return;
        if (port < 1024 || port > 65535 || port == panelPort) {
            LOGGER.warning("Jali WebSocket ping disabled because its port is invalid or is the panel port.");
            return;
        }

        try {
            InetAddress address = InetAddress.getByName(
                    core.configuration().getPanelProperty("bindAddress", "127.0.0.1"));
            if (!address.isLoopbackAddress()) return;
            PingServer candidate = new PingServer(new InetSocketAddress(address, port), panelPort);
            server = candidate;
            candidate.start();
            if (!candidate.startup.await(2, TimeUnit.SECONDS) || !candidate.started) stopServer();
        } catch (InterruptedException exception) {
            stopServer();
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException exception) {
            stopServer();
            LOGGER.warning("Jali WebSocket ping unavailable. HTTP connection checks remain available.");
        }
    }

    @Override
    public synchronized void stop() {
        if (http != null) {
            http.removeRoute("GET", DISCOVERY_ROUTE);
            http = null;
        }
        stopServer();
    }

    private void stopServer() {
        PingServer previous = server;
        server = null;
        if (previous != null) {
            try {
                previous.stop(2000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private HTTP.Response discovery(HTTP.Request request) {
        if (request.localAddress().getPort() != panelPort
                || !request.remoteAddress().getAddress().isLoopbackAddress()) {
            return HTTP.Response.text(404, "Not found.");
        }
        Authentication.Session session = authentication.currentSession(request);
        if (session == null) {
            return HTTP.Response.json(401, Map.of("error", "unauthorized"));
        }
        int port = activePort();
        if (port == 0 || session.mustChangePassword()) {
            return HTTP.Response.noContent().withHeader("Cache-Control", "no-store");
        }
        return HTTP.Response.json(Map.of("port", port)).withHeader("Cache-Control", "no-store");
    }

    /** Lists only fixed loopback CSP sources for the Workbench page. */
    public String connectSources() {
        int port = activePort();
        if (port == 0) return "";
        return " ws://127.0.0.1:" + port + " ws://localhost:" + port + " ws://[::1]:" + port;
    }

    private int activePort() {
        PingServer current = server;
        return current != null && current.started ? current.getPort() : 0;
    }

    private final class PingServer extends WebSocketServer {
        private final int managementPort;
        private final CountDownLatch startup = new CountDownLatch(1);
        private final SocketAdmission admission = new SocketAdmission();
        private volatile boolean started;

        PingServer(InetSocketAddress address, int managementPort) {
            super(address, 2, List.of(new LimitedDraft()));
            this.managementPort = managementPort;
            setDaemon(true);
            setTcpNoDelay(true);
            setMaxPendingConnections(MAX_CONNECTIONS);
            setConnectionLostTimeout(0);
            setWebSocketFactory(admission);
        }

        @Override
        public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(
                WebSocket socket, Draft draft, ClientHandshake request) throws InvalidDataException {
            String host = request.getFieldValue("Host");
            String origin = request.getFieldValue("Origin");
            boolean localPanel = PANEL_HOSTS.stream().anyMatch(name ->
                    (name + ":" + getPort()).equalsIgnoreCase(host)
                    && ("http://" + name + (managementPort == 80 ? "" : ":" + managementPort)).equals(origin));
            if (!localPanel || !SOCKET_PATH.equals(request.getResourceDescriptor())) {
                throw new InvalidDataException(CloseFrame.POLICY_VALIDATION, "Connection unavailable.");
            }

            InetSocketAddress remote = socket.getRemoteSocketAddress();
            Authentication.Session session = authentication.connectionProbeSession(
                    request.getFieldValue("Cookie"), remote == null ? null : remote.getAddress());
            if (session == null || session.mustChangePassword()) {
                throw new InvalidDataException(CloseFrame.POLICY_VALIDATION, "Connection unavailable.");
            }
            return super.onWebsocketHandshakeReceivedAsServer(socket, draft, request);
        }

        @Override
        public void onStart() {
            started = true;
            startup.countDown();
            LOGGER.info(() -> "Jali WebSocket ping listening on " + getAddress());
        }

        @Override
        public void onError(WebSocket socket, Exception exception) {
            if (socket == null) {
                started = false;
                startup.countDown();
                LOGGER.warning("Jali WebSocket ping unavailable. HTTP connection checks remain available.");
            }
        }

        @Override
        public void onOpen(WebSocket socket, ClientHandshake request) { }

        @Override
        public void onClose(WebSocket socket, int code, String reason, boolean remote) { }

        @Override
        public void onMessage(WebSocket socket, String message) {
            if (socket.isOpen() && PING.matcher(message).matches()) {
                socket.send("pong:" + message.substring(5));
                socket.close(CloseFrame.NORMAL);
            } else {
                socket.close(CloseFrame.POLICY_VALIDATION);
            }
        }

        @Override
        public void onMessage(WebSocket socket, ByteBuffer message) {
            socket.close(CloseFrame.REFUSE);
        }
    }

    /** Bounds request headers and frames while leaving parsing to the library. */
    private static final class LimitedDraft extends Draft_6455 {
        LimitedDraft() {
            super(List.of(), 64);
        }

        @Override
        public Draft copyInstance() {
            return new LimitedDraft();
        }

        @Override
        public Handshakedata translateHandshake(ByteBuffer input) throws InvalidHandshakeException {
            if (input.remaining() > 16_384) throw new InvalidHandshakeException("Request too large.");
            return super.translateHandshake(input);
        }
    }

    /** Applies admission and timeout to sockets before the handshake completes. */
    private static final class SocketAdmission implements WebSocketServerFactory {
        private final DefaultWebSocketServerFactory factory = new DefaultWebSocketServerFactory();
        private final Map<SocketChannel, PendingConnection> sockets = new ConcurrentHashMap<>();
        private final ScheduledExecutorService reaper = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "jali-websocket-timeout");
            thread.setDaemon(true);
            return thread;
        });

        SocketAdmission() {
            reaper.scheduleWithFixedDelay(() -> {
                long now = System.nanoTime();
                sockets.entrySet().removeIf(entry -> {
                    if (!entry.getKey().isOpen()) return true;
                    if (now - entry.getValue().deadline() < 0) return false;
                    entry.getValue().socket().closeConnection(CloseFrame.GOING_AWAY, "Probe timed out.");
                    return true;
                });
            }, 1, 1, TimeUnit.SECONDS);
        }

        @Override
        public WebSocketImpl createWebSocket(WebSocketAdapter listener, Draft draft) {
            return factory.createWebSocket(listener, draft);
        }

        @Override
        public WebSocketImpl createWebSocket(WebSocketAdapter listener, List<Draft> drafts) {
            return factory.createWebSocket(listener, drafts);
        }

        @Override
        public synchronized SocketChannel wrapChannel(SocketChannel channel, SelectionKey key) throws IOException {
            if (sockets.size() >= MAX_CONNECTIONS || reaper.isShutdown()) {
                channel.close();
                throw new IOException("Connection unavailable.");
            }
            sockets.put(channel, new PendingConnection((WebSocket) key.attachment(),
                    System.nanoTime() + CONNECTION_LIFETIME));
            return channel;
        }

        @Override
        public synchronized void close() {
            reaper.shutdownNow();
            sockets.values().forEach(entry -> entry.socket().closeConnection(CloseFrame.GOING_AWAY, ""));
            sockets.clear();
        }

        private record PendingConnection(WebSocket socket, long deadline) { }
    }
}
