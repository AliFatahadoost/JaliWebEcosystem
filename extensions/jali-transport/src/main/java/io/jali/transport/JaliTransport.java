package io.jali.transport;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Starts one or two loopback listeners in front of an existing Jali Workbench. */
public final class JaliTransport {
    private static final int BACKLOG = 32;

    private JaliTransport() {}

    public static void main(String[] arguments) {
        if (arguments.length == 1 && "--help".equals(arguments[0])) {
            System.out.println("""
                    java -jar jali-transport.jar --mode http|https|both
                      [--upstream-port 19090] [--http-port 9090] [--https-port 9443]
                      [--keystore <absolute PKCS#12 path>] [--password-env JALI_TLS_STORE_PASSWORD]
                    """);
            return;
        }
        try {
            run(TransportOptions.parse(arguments));
        } catch (IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            System.exit(2);
        } catch (java.security.GeneralSecurityException exception) {
            System.err.println("Could not load the configured TLS private key and certificate chain.");
            System.exit(1);
        } catch (IOException exception) {
            System.err.println("Could not start the requested listeners. Check the keystore, password and ports.");
            System.exit(1);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void run(TransportOptions options)
            throws IOException, InterruptedException, java.security.GeneralSecurityException {
        SSLContext tls = options.mode().usesHttps() ? options.loadTls() : null;
        ThreadPoolExecutor workers = new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32));
        List<HttpServer> servers = new ArrayList<>(2);
        CountDownLatch stopped = new CountDownLatch(1);
        WorkbenchProxy proxy = new WorkbenchProxy(options.upstreamPort());
        Thread shutdown = new Thread(() -> {
            close(servers, workers);
            stopped.countDown();
        }, "jali-transport-shutdown");
        boolean shutdownRegistered = false;
        try {
            // Bind all requested sockets before serving on any of them.
            if (options.mode().usesHttp()) {
                servers.add(HttpServer.create(TransportOptions.loopback(options.httpPort()), BACKLOG));
            }
            if (tls != null) {
                HttpsServer secure = HttpsServer.create(TransportOptions.loopback(options.httpsPort()), BACKLOG);
                servers.add(secure);
                secure.setHttpsConfigurator(new HttpsConfigurator(tls) {
                    @Override
                    public void configure(com.sun.net.httpserver.HttpsParameters parameters) {
                        var settings = getSSLContext().getDefaultSSLParameters();
                        settings.setProtocols(new String[] {"TLSv1.3", "TLSv1.2"});
                        parameters.setSSLParameters(settings);
                    }
                });
            }
            for (HttpServer server : servers) {
                server.setExecutor(workers);
                server.createContext("/", proxy);
                server.start();
            }
            Runtime.getRuntime().addShutdownHook(shutdown);
            shutdownRegistered = true;
            for (HttpServer server : servers) {
                String scheme = server instanceof HttpsServer ? "https" : "http";
                System.out.printf("Jali Workbench at %s://127.0.0.1:%d/%n", scheme, server.getAddress().getPort());
            }
            stopped.await();
        } finally {
            if (!shutdownRegistered) {
                close(servers, workers);
            } else if (stopped.getCount() != 0) {
                try {
                    if (Runtime.getRuntime().removeShutdownHook(shutdown)) close(servers, workers);
                } catch (IllegalStateException ignored) {
                    // The shutdown hook owns cleanup once JVM shutdown has started.
                }
            }
        }
    }

    private static void close(List<HttpServer> servers, ThreadPoolExecutor workers) {
        for (HttpServer server : servers) server.stop(0);
        workers.shutdownNow();
    }
}
