package de.mhus.nimbus.world.shared.redis;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/**
 * Runs actions one after the other over all pods.
 *
 * @param busy message if others do not finish in time
 */
public record WaitingLock(WorldRedisLockService lockService, Duration ttl, Duration maxWait, String busy) {

    private static final long RETRY_MS = 200;

    /** Others did not finish in time, the action has not been started. */
    public static class BusyException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        public BusyException(String message) {
            super(message);
        }
    }

    /** Run the action, wait until others have finished. */
    public <T> T call(String key, Supplier<T> action) {
        Instant deadline = Instant.now().plus(maxWait);
        String token = lockService.acquireGenericLock(key, ttl);
        while (token == null) {
            if (!Instant.now().isBefore(deadline)) {
                throw new BusyException(busy);
            }
            try {
                Thread.sleep(RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for " + key, e);
            }
            token = lockService.acquireGenericLock(key, ttl);
        }
        try {
            return action.get();
        } finally {
            lockService.releaseGenericLock(key, token);
        }
    }
}
