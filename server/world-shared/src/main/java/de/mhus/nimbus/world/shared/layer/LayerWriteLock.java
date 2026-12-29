package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Lets only one pod at a time write commits into a layer. */
@Component
@RequiredArgsConstructor
class LayerWriteLock {

    private static final Duration TTL = Duration.ofMinutes(5);
    private static final Duration MAX_WAIT = Duration.ofMinutes(1);
    private static final long RETRY_MS = 200;

    private final WorldRedisLockService lockService;

    /** Run the action, wait until others have finished. */
    <T> T call(String baseWorldId, String layerDataId, Supplier<T> action) {
        String key = keyOf(baseWorldId, layerDataId);
        Instant deadline = Instant.now().plus(MAX_WAIT);
        String token = lockService.acquireGenericLock(key, TTL);
        while (token == null) {
            if (Instant.now().isAfter(deadline)) {
                throw new IllegalStateException("The layer is being written by someone else, try again later");
            }
            try {
                Thread.sleep(RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for the layer", e);
            }
            token = lockService.acquireGenericLock(key, TTL);
        }
        try {
            return action.get();
        } finally {
            lockService.releaseGenericLock(key, token);
        }
    }

    /**
     * Run the action unless someone else is writing.
     *
     * @return false if it was not run
     */
    boolean tryRun(String baseWorldId, String layerDataId, Runnable action) {
        String key = keyOf(baseWorldId, layerDataId);
        String token = lockService.acquireGenericLock(key, TTL);
        if (token == null) {
            return false;
        }
        try {
            action.run();
            return true;
        } finally {
            lockService.releaseGenericLock(key, token);
        }
    }

    private static String keyOf(String baseWorldId, String layerDataId) {
        return "layer-write:" + baseWorldId + ":" + layerDataId;
    }
}
