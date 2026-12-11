package io.jali.authentication;

import io.jali.config.Configuration;
import io.jali.config.ProtectedSecrets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Local owner's TOTP state. Mutated under the Authentication lock. */
final class OwnerMfa {
    private static final String PROPERTY = "owner.mfa.state";
    private static final String PURPOSE = "owner.mfa.totp";
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final long PERIOD_SECONDS = 30;
    private static final int RECOVERY_COUNT = 8;
    private static final int SECRET_LENGTH = 20;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    private final Configuration configuration;
    private String previousEnvelope;
    private State cachedState;

    OwnerMfa(Configuration configuration) {
        this.configuration = configuration;
    }

    State read() throws IOException {
        String envelope = configuration.getSecurityProperty(PROPERTY, "");
        if (envelope.isEmpty()) return null;
        if (envelope.equals(previousEnvelope)) return cachedState;
        byte[] raw = ProtectedSecrets.open(PURPOSE, envelope);
        try {
            String[] lines = new String(raw, StandardCharsets.US_ASCII).split("\n", -1);
            if (lines.length < 3 || !"v1".equals(lines[0]) || lines.length > RECOVERY_COUNT + 3) {
                throw new IOException("Owner MFA state is invalid.");
            }
            byte[] seed = Base64.getUrlDecoder().decode(lines[1]);
            long counter = Long.parseLong(lines[2]);
            if (seed.length != SECRET_LENGTH || counter < 0) throw new IOException("Owner MFA state is invalid.");
            var hashes = new HashSet<String>();
            for (int i = 3; i < lines.length; i++) {
                if (!lines[i].matches("[A-Za-z0-9_-]{43}") || !hashes.add(lines[i])) {
                    throw new IOException("Owner MFA state is invalid.");
                }
            }
            cachedState = new State(seed, counter, Set.copyOf(hashes));
            previousEnvelope = envelope;
            return cachedState;
        } catch (IllegalArgumentException exception) {
            throw new IOException("Owner MFA state is invalid.", exception);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    void write(State state) throws IOException {
        if (state == null) {
            configuration.setSecurityProperty(PROPERTY, "");
            cachedState = null;
            previousEnvelope = null;
            return;
        }
        var contents = new ArrayList<>(List.of("v1", BASE64.encodeToString(state.seed), Long.toString(state.counter)));
        contents.addAll(state.recoveryHashes);
        byte[] raw = String.join("\n", contents).getBytes(StandardCharsets.US_ASCII);
        try {
            String envelope = ProtectedSecrets.seal(PURPOSE, raw);
            configuration.setSecurityProperty(PROPERTY, envelope);
            cachedState = state;
            previousEnvelope = envelope;
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
    }

    static byte[] generateSeed() {
        byte[] seed = new byte[SECRET_LENGTH];
        RANDOM.nextBytes(seed);
        return seed;
    }

    static String provisioningSecret(byte[] seed) {
        StringBuilder text = new StringBuilder(seed.length * 8 / 5);
        int buffer = 0;
        int bits = 0;
        for (byte value : seed) {
            buffer = (buffer << 8) | Byte.toUnsignedInt(value);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                text.append(BASE32.charAt((buffer >>> bits) & 31));
            }
        }
        if (bits > 0) text.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        return text.toString();
    }

    static String provisioningUri(String username, String secret) {
        String label = URLEncoder.encode(username, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/Jali:" + label + "?secret=" + secret + "&issuer=Jali&algorithm=SHA1&digits=6&period=30";
    }

    /** Finds the first unused valid TOTP step within one interval of the server clock. */
    static long verifyTotp(byte[] seed, String code, Instant now, long lastUsed) {
        if (code == null || !code.matches("[0-9]{6}")) return -1;
        long current = now.getEpochSecond() / PERIOD_SECONDS;
        byte[] provided = code.getBytes(StandardCharsets.US_ASCII);
        for (long step : new long[] { current, current - 1, current + 1 }) {
            if (step > lastUsed && MessageDigest.isEqual(provided, otp(seed, step))) return step;
        }
        return -1;
    }

    private static byte[] otp(byte[] seed, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(seed, "HmacSHA1"));
            byte[] digest = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset = digest[digest.length - 1] & 15;
            int truncated = ByteBuffer.wrap(digest, offset, Integer.BYTES).getInt() & Integer.MAX_VALUE;
            return String.format(Locale.ROOT, "%06d", truncated % 1_000_000).getBytes(StandardCharsets.US_ASCII);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA1 unavailable.", exception);
        }
    }

    static Recovery issueRecoveryCodes() {
        var hashes = new HashSet<String>();
        var codes = new ArrayList<String>();
        while (codes.size() < RECOVERY_COUNT) {
            byte[] entropy = new byte[20];
            RANDOM.nextBytes(entropy);
            String encoded = provisioningSecret(entropy);
            Arrays.fill(entropy, (byte) 0);
            String hash = recoveryHash(encoded);
            if (!hashes.add(hash)) continue;
            codes.add(String.join("-", encoded.substring(0, 8), encoded.substring(8, 16),
                    encoded.substring(16, 24), encoded.substring(24, 32)));
        }
        return new Recovery(List.copyOf(codes), Set.copyOf(hashes));
    }

    private static String recoveryHash(String code) {
        try {
            return BASE64.encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("SHA-256 unavailable.", exception);
        }
    }

    static Factor verify(State state, String code, boolean allowRecovery, Instant now) {
        long step = verifyTotp(state.seed, code, now, state.counter);
        if (step >= 0) return new Factor(new State(state.seed, step, state.recoveryHashes), false);

        if (!allowRecovery || code == null || code.length() > 35) return null;
        String normalized = code.toUpperCase(Locale.ROOT).replace("-", "");
        if (!normalized.matches("[A-Z2-7]{32}")) return null;
        String hash = recoveryHash(normalized);
        var remaining = new HashSet<>(state.recoveryHashes);
        if (!remaining.remove(hash)) return null;
        return new Factor(new State(state.seed, state.counter, Set.copyOf(remaining)), true);
    }

    record State(byte[] seed, long counter, Set<String> recoveryHashes) {}
    record Recovery(List<String> codes, Set<String> hashes) {}
    record Factor(State state, boolean recoveryUsed) {}
}
