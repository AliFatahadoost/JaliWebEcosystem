package io.jali.transport;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

record TransportOptions(Mode mode, int upstreamPort, int httpPort, int httpsPort,
                        Path keystore, String passwordEnv) {
    private static final Set<String> OPTIONS = Set.of("--mode", "--upstream-port", "--http-port", "--https-port",
            "--keystore", "--password-env");
    static final String DEFAULT_PASSWORD_ENV = "JALI_TLS_STORE_PASSWORD";

    enum Mode {
        HTTP, HTTPS, BOTH;

        boolean usesHttp() {
            return this != HTTPS;
        }

        boolean usesHttps() {
            return this != HTTP;
        }
    }

    static TransportOptions parse(String[] arguments) {
        Map<String, String> values = new HashMap<>();
        for (int index = 0; index < arguments.length; index += 2) {
            String name = arguments[index];
            if (!OPTIONS.contains(name) || index + 1 >= arguments.length || values.containsKey(name)) {
                throw new IllegalArgumentException("Provide each recognized option once with a value. Use --help.");
            }
            values.put(name, arguments[index + 1]);
        }

        Mode mode;
        try {
            mode = Mode.valueOf(values.getOrDefault("--mode", "http").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("--mode must be http, https, or both.");
        }
        int upstream = port(values, "--upstream-port", 19090);
        int http = port(values, "--http-port", 9090);
        int https = port(values, "--https-port", 9443);
        if ((mode.usesHttp() && upstream == http) || (mode.usesHttps() && upstream == https)
                || (mode == Mode.BOTH && http == https)) {
            throw new IllegalArgumentException("The upstream port and enabled listener ports must be distinct.");
        }

        String passwordEnv = values.getOrDefault("--password-env", DEFAULT_PASSWORD_ENV);
        Path keystore = null;
        if (mode.usesHttps()) {
            String keyPath = values.get("--keystore");
            if (keyPath == null || keyPath.isBlank()) {
                throw new IllegalArgumentException("HTTPS requires --keystore with an absolute PKCS#12 path.");
            }
            keystore = Path.of(keyPath);
            if (!keystore.isAbsolute() || !Files.isRegularFile(keystore)) {
                throw new IllegalArgumentException("--keystore must point to an existing, absolute PKCS#12 file.");
            }
            if (!passwordEnv.matches("[A-Z_][A-Z0-9_]{0,79}")) {
                throw new IllegalArgumentException("--password-env must name an environment variable.");
            }
        } else if (values.containsKey("--keystore") || values.containsKey("--password-env")) {
            throw new IllegalArgumentException("Keystore options apply to https and both modes.");
        }
        return new TransportOptions(mode, upstream, http, https, keystore, passwordEnv);
    }

    SSLContext loadTls() throws IOException, GeneralSecurityException {
        String secret = System.getenv(passwordEnv);
        if (secret == null || secret.isEmpty()) {
            throw new IllegalArgumentException("Set the configured keystore password environment variable.");
        }
        char[] password = secret.toCharArray();
        try {
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(keystore)) {
                store.load(input, password);
            }
            var aliases = store.aliases();
            boolean hasPrivateKey = false;
            while (aliases.hasMoreElements()) {
                if (store.entryInstanceOf(aliases.nextElement(), KeyStore.PrivateKeyEntry.class)) {
                    hasPrivateKey = true;
                    break;
                }
            }
            if (!hasPrivateKey) throw new GeneralSecurityException("The keystore needs a private key and certificate chain.");
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(store, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(), null, null);
            return context;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static InetSocketAddress loopback(int port) {
        return new InetSocketAddress("127.0.0.1", port);
    }

    private static int port(Map<String, String> values, String name, int fallback) {
        try {
            int port = Integer.parseInt(values.getOrDefault(name, Integer.toString(fallback)));
            if (port >= 1 && port <= 65_535) return port;
        } catch (NumberFormatException ignored) {
            // Use the same message for malformed and out of range values.
        }
        throw new IllegalArgumentException(name + " must be a port from 1 to 65535.");
    }
}
