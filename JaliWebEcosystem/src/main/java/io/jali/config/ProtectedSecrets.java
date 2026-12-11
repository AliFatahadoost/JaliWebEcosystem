package io.jali.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Local secret envelopes scoped to the login account, provider, and purpose. */
public final class ProtectedSecrets {
    private static final String PREFIX = "jali-secret:";
    private static final String WINDOWS = PREFIX + "dpapi-v1:";
    private static final String POSIX = PREFIX + "aes-gcm-v1:";
    private static final int NONCE_SIZE = 12;
    private static final int MAX_SECRET_BYTES = 16_384;
    private static final int MAX_ENVELOPE_LENGTH = 32_768;
    private static final int PROCESS_TIMEOUT_SECONDS = 12;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final EnumSet<PosixFilePermission> KEY_PERMISSIONS = EnumSet.of(
            PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

    // The operation is selected by a constant supplied by Jali. Secret and purpose data always travel on stdin.
    private static final String WINDOWS_SCRIPT = """
            $ErrorActionPreference = 'Stop'
            Add-Type -AssemblyName System.Security
            $operation = [Console]::ReadLine()
            $value = [Convert]::FromBase64String([Console]::ReadLine())
            $entropy = [Convert]::FromBase64String([Console]::ReadLine())
            $scope = [Security.Cryptography.DataProtectionScope]::CurrentUser
            if ($operation -ceq 'seal') {
                $result = [Security.Cryptography.ProtectedData]::Protect($value, $entropy, $scope)
            } elseif ($operation -ceq 'open') {
                $result = [Security.Cryptography.ProtectedData]::Unprotect($value, $entropy, $scope)
            } else {
                exit 1
            }
            [Console]::Write([Convert]::ToBase64String($result))
            """;

    private ProtectedSecrets() { }

    public static boolean isEnvelope(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public static String seal(String purpose, byte[] plaintext) throws IOException {
        if (plaintext == null || plaintext.length == 0 || plaintext.length > MAX_SECRET_BYTES) {
            throw new IOException("Invalid secret length.");
        }
        byte[] context = context(purpose);
        boolean windows = isWindows();
        byte[] sealed = windows ? dpapi("seal", plaintext, context) : posix(true, plaintext, context);
        try {
            return (windows ? WINDOWS : POSIX) + Base64.getEncoder().encodeToString(sealed);
        } finally {
            Arrays.fill(sealed, (byte) 0);
        }
    }

    public static byte[] open(String purpose, String envelope) throws IOException {
        if (envelope == null || envelope.length() > MAX_ENVELOPE_LENGTH) {
            throw new IOException("Invalid protected secret envelope.");
        }
        byte[] context = context(purpose);
        boolean windows = isWindows();
        String provider = windows ? WINDOWS : POSIX;
        if (!envelope.startsWith(provider)) {
            throw new IOException("The secret requires its original operating-system protection provider.");
        }
        byte[] sealed;
        try {
            sealed = Base64.getDecoder().decode(envelope.substring(provider.length()));
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid protected secret envelope.");
        }
        try {
            return windows ? dpapi("open", sealed, context) : posix(false, sealed, context);
        } finally {
            Arrays.fill(sealed, (byte) 0);
        }
    }

    private static byte[] context(String purpose) throws IOException {
        if (purpose == null || !purpose.matches("[a-zA-Z0-9._-]{1,128}")) throw new IOException("Invalid secret purpose.");
        return (PREFIX + purpose).getBytes(StandardCharsets.UTF_8);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    private static byte[] dpapi(String operation, byte[] value, byte[] context) throws IOException {
        String root = System.getenv("SystemRoot");
        if (root == null || root.isBlank()) throw new IOException("Windows DPAPI is unavailable.");
        Path powershell = Path.of(root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        if (!powershell.isAbsolute() || !Files.isRegularFile(powershell)) {
            throw new IOException("Windows DPAPI PowerShell provider is unavailable.");
        }
        Process process = new ProcessBuilder(powershell.toString(), "-NoLogo", "-NoProfile", "-NonInteractive",
                "-Command", WINDOWS_SCRIPT).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        FutureTask<byte[]> output = new FutureTask<>(() -> {
            try (var input = process.getInputStream()) {
                return input.readNBytes(MAX_ENVELOPE_LENGTH + 1);
            }
        });
        Thread reader = new Thread(output, "jali-dpapi-output");
        reader.setDaemon(true);
        reader.start();
        FutureTask<Void> input = new FutureTask<>(() -> {
            byte[] encoded = Base64.getEncoder().encode(value);
            try (var stream = process.getOutputStream()) {
                stream.write(operation.getBytes(StandardCharsets.US_ASCII));
                stream.write('\n');
                stream.write(encoded);
                stream.write('\n');
                stream.write(Base64.getEncoder().encode(context));
                stream.write('\n');
            } finally {
                Arrays.fill(encoded, (byte) 0);
            }
            return null;
        });
        Thread writer = new Thread(input, "jali-dpapi-input");
        writer.setDaemon(true);
        writer.start();
        try {
            if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("Windows DPAPI could not process the secret for this account.");
            }
            input.get(1, TimeUnit.SECONDS);
            byte[] encoded = output.get(1, TimeUnit.SECONDS);
            try {
                if (encoded.length == 0 || encoded.length > MAX_ENVELOPE_LENGTH) {
                    throw new IOException("Windows DPAPI returned an invalid secret envelope.");
                }
                return Base64.getDecoder().decode(encoded);
            } finally {
                Arrays.fill(encoded, (byte) 0);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Windows DPAPI operation was interrupted.");
        } catch (ExecutionException | TimeoutException | IllegalArgumentException exception) {
            throw new IOException("Windows DPAPI returned an invalid secret envelope.");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private static byte[] posix(boolean encrypt, byte[] value, byte[] context) throws IOException {
        byte[] key = posixKey();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] nonce = new byte[NONCE_SIZE];
            if (encrypt) {
                RANDOM.nextBytes(nonce);
            } else {
                if (value.length < NONCE_SIZE + 16) throw new IOException("Invalid protected secret envelope.");
                System.arraycopy(value, 0, nonce, 0, nonce.length);
            }
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(context);
            if (!encrypt) return cipher.doFinal(value, nonce.length, value.length - nonce.length);
            byte[] ciphertext = cipher.doFinal(value);
            byte[] result = Arrays.copyOf(nonce, nonce.length + ciphertext.length);
            System.arraycopy(ciphertext, 0, result, nonce.length, ciphertext.length);
            return result;
        } catch (GeneralSecurityException exception) {
            throw new IOException("The operating-system credential could not process the protected secret.");
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] posixKey() throws IOException {
        String configured = System.getenv("JALI_SECRET_KEY_FILE");
        if (configured == null || configured.isBlank()) {
            throw new IOException("Set JALI_SECRET_KEY_FILE to the service's OS-managed credential file.");
        }
        Path key = Path.of(configured);
        if (!key.isAbsolute() || !Files.isRegularFile(key, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("JALI_SECRET_KEY_FILE must refer to an absolute, regular credential file.");
        }
        try {
            var permissions = Files.getPosixFilePermissions(key, LinkOption.NOFOLLOW_LINKS);
            if (!permissions.contains(PosixFilePermission.OWNER_READ) || !KEY_PERMISSIONS.containsAll(permissions)) {
                throw new IOException("The service credential file must be readable only by its owner (0400 or 0600).");
            }
        } catch (UnsupportedOperationException exception) {
            throw new IOException("The service credential requires POSIX file permissions.");
        }
        try (var input = Files.newInputStream(key, LinkOption.NOFOLLOW_LINKS)) {
            byte[] value = input.readNBytes(33);
            if (value.length == 32) return value;
            Arrays.fill(value, (byte) 0);
            throw new IOException("The service credential file must contain exactly 32 random bytes.");
        }
    }
}
