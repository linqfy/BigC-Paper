package dev.linqfy.bigCasares.modules.auth;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/** Tracks address lockouts and account backoff across connections. */
public final class LoginAttemptLimiter {

    private static final int MAX_TRACKED_KEYS = 16_384;
    private final int maxFailures;
    private final long windowMillis;
    private final long lockMillis;
    private final Map<String, AddressAttempts> addresses = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, AccountAttempts> accounts = new LinkedHashMap<>(16, 0.75f, true);

    public LoginAttemptLimiter(int maxFailures, long windowMillis, long lockMillis) {
        this.maxFailures = maxFailures;
        this.windowMillis = windowMillis;
        this.lockMillis = lockMillis;
    }

    public synchronized boolean recordFailure(String addressKey, long nowMillis) {
        AddressAttempts attempts = address(addressKey);
        attempts.recent.removeIf(time -> nowMillis - time > windowMillis);
        attempts.recent.addLast(nowMillis);
        if (attempts.recent.size() >= maxFailures) {
            attempts.recent.clear();
            attempts.lockedUntil = Math.max(attempts.lockedUntil, nowMillis + lockMillis);
        }
        return attempts.lockedUntil > nowMillis;
    }

    public synchronized void recordAccountFailure(String accountKey, long nowMillis) {
        AccountAttempts previous = accounts.get(accountKey);
        int failures = previous == null || previous.expiresAt() < nowMillis ? 0 : previous.failures();
        long pause = Math.min(lockMillis, 1_000L << Math.min(failures, 20));
        long until = nowMillis + pause;
        accounts.put(accountKey, new AccountAttempts(Math.min(failures + 1, 21), until, until + windowMillis));
        bound(accounts);
    }

    public synchronized void recordAccountSuccess(String accountKey) {
        accounts.remove(accountKey);
    }

    public synchronized long accountLockRemainingMillis(String accountKey, long nowMillis) {
        AccountAttempts attempts = accounts.get(accountKey);
        return attempts == null ? 0L : Math.max(0L, attempts.lockedUntil() - nowMillis);
    }

    public synchronized long lockRemainingMillis(String addressKey, long nowMillis) {
        AddressAttempts attempts = addresses.get(addressKey);
        return attempts == null ? 0L : Math.max(0L, attempts.lockedUntil - nowMillis);
    }

    public synchronized void lock(String addressKey, long nowMillis, long durationMillis) {
        AddressAttempts attempts = address(addressKey);
        attempts.lockedUntil = Math.max(attempts.lockedUntil, nowMillis + durationMillis);
    }

    synchronized boolean allowConnection(String addressKey, long nowMillis) {
        AddressAttempts attempts = address(addressKey);
        attempts.joins.removeIf(time -> nowMillis - time > 10_000L);
        if (attempts.joins.size() >= 10) {
            return false;
        }
        attempts.joins.addLast(nowMillis);
        return true;
    }

    synchronized boolean allowRegistration(String addressKey, long nowMillis) {
        AddressAttempts attempts = address(addressKey);
        if (Math.max(attempts.nextRegistration, attempts.lockedUntil) > nowMillis) {
            return false;
        }
        attempts.nextRegistration = nowMillis + 2_000L;
        return true;
    }

    synchronized void prune(long nowMillis) {
        accounts.values().removeIf(attempts -> attempts.expiresAt() < nowMillis);
        addresses.values().removeIf(attempts -> attempts.lockedUntil <= nowMillis
            && attempts.nextRegistration <= nowMillis
            && (attempts.recent.isEmpty() || nowMillis - attempts.recent.peekLast() > windowMillis)
            && (attempts.joins.isEmpty() || nowMillis - attempts.joins.peekLast() > 10_000L));
    }

    private AddressAttempts address(String key) {
        AddressAttempts result = addresses.computeIfAbsent(key, ignored -> new AddressAttempts());
        bound(addresses);
        return result;
    }

    private static void bound(Map<?, ?> map) {
        if (map.size() > MAX_TRACKED_KEYS) {
            var keys = map.keySet().iterator();
            keys.next();
            keys.remove();
        }
    }

    private static final class AddressAttempts {
        private final Deque<Long> recent = new ArrayDeque<>();
        private final Deque<Long> joins = new ArrayDeque<>();
        private long lockedUntil;
        private long nextRegistration;
    }

    private record AccountAttempts(int failures, long lockedUntil, long expiresAt) {
    }
}
