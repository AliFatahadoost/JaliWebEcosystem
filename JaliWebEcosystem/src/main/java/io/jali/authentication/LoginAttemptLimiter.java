package io.jali.authentication;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Bounds concurrent credential checks and failed attempts by account and direct peer. */
final class LoginAttemptLimiter {
    private static final int MAX_TRACKED_KEYS = 4096;
    private static final int MAX_CONCURRENT_PER_PEER = 4;
    private static final int MAX_PEER_WINDOW_SECONDS = 300;
    private static final long NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    private final Map<String, Window> peers = new HashMap<>();
    private final Map<String, Window> accounts = new HashMap<>();

    synchronized Admission begin(String peerKey, String accountKey, int maxAttempts, int windowSeconds, long now) {
        int peerWindowSeconds = Math.min(windowSeconds, MAX_PEER_WINDOW_SECONDS);
        Window peer = window(peers, peerKey, peerWindowSeconds, now);
        if (peer == null) return new Admission(null, null, 1, true);

        int peerLimit = Math.max(10, maxAttempts * 3);
        int peerRetry = peer.retryAfterSeconds(peerLimit, peerWindowSeconds, now);
        if (peerRetry > 0) return new Admission(null, null, peerRetry, true);
        if (peer.pending >= MAX_CONCURRENT_PER_PEER || peer.failures + peer.pending >= peerLimit) {
            return new Admission(null, null, 1, false);
        }

        Window account = window(accounts, accountKey, windowSeconds, now);
        if (account == null) return new Admission(null, null, 1, false);
        int accountRetry = account.retryAfterSeconds(maxAttempts, windowSeconds, now);
        if (accountRetry > 0) return new Admission(null, null, accountRetry, false);
        if (account.failures + account.pending >= maxAttempts) return new Admission(null, null, 1, false);

        peer.pending++;
        account.pending++;
        return new Admission(peer, account, 0, false);
    }

    synchronized void finish(Admission admission, int status, int windowSeconds, long now) {
        admission.peer.pending--;
        admission.account.pending--;
        if (status == 401) {
            admission.peer.recordFailure(Math.min(windowSeconds, MAX_PEER_WINDOW_SECONDS), now);
            admission.account.recordFailure(windowSeconds, now);
        } else if (status == 200) {
            admission.account.failures = 0;
        }
    }

    private static Window window(Map<String, Window> windows, String key, int seconds, long now) {
        Window existing = windows.get(key);
        if (existing != null) return existing;
        if (windows.size() >= MAX_TRACKED_KEYS) {
            windows.values().removeIf(window -> window.pending == 0 && window.remainingNanos(seconds, now) <= 0);
            if (windows.size() >= MAX_TRACKED_KEYS) return null;
        }
        Window created = new Window();
        windows.put(key, created);
        return created;
    }

    record Admission(Window peer, Window account, int retryAfterSeconds, boolean peerCooldown) {}

    private static final class Window {
        private long started;
        private int failures;
        private int pending;

        private long remainingNanos(int seconds, long now) {
            return failures == 0 ? 0 : TimeUnit.SECONDS.toNanos(seconds) - (now - started);
        }

        private int retryAfterSeconds(int maximum, int seconds, long now) {
            long remaining = remainingNanos(seconds, now);
            if (remaining <= 0) failures = 0;
            return failures < maximum ? 0 : (int) ((remaining + NANOS_PER_SECOND - 1) / NANOS_PER_SECOND);
        }

        private void recordFailure(int seconds, long now) {
            if (remainingNanos(seconds, now) <= 0) {
                failures = 0;
                started = now;
            }
            failures++;
        }
    }
}
