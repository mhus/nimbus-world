package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.world.shared.redis.WaitingLock;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Lets only one pod at a time write commits into a layer. */
@Component
@RequiredArgsConstructor
class LayerWriteLock {

    private static final Duration TTL = Duration.ofMinutes(5);
    private static final Duration MAX_WAIT = Duration.ofMinutes(1);

    private final WorldRedisLockService lockService;

    /** Run the action, wait until others have finished. */
    <T> T call(String baseWorldId, String layerDataId, Supplier<T> action) {
        return new WaitingLock(
                        lockService, TTL, MAX_WAIT, "The layer is being written by someone else, try again later")
                .call(keyOf(baseWorldId, layerDataId), action);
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
