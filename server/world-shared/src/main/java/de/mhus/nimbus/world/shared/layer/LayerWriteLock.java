package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.world.shared.redis.WaitingLock;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Lets only one at a time change the models or the terrain of a layer. Who has the lock
 * can take it again, so that a change can consist of steps that are locked on their own.
 */
@Component
@RequiredArgsConstructor
class LayerWriteLock {

    private static final Duration TTL = Duration.ofMinutes(5);
    private static final Duration MAX_WAIT = Duration.ofMinutes(1);

    private final WorldRedisLockService lockService;
    private final ThreadLocal<Set<String>> heldKeys = ThreadLocal.withInitial(HashSet::new);

    /** Run the action, wait until others have finished. */
    <T> T call(String baseWorldId, String layerDataId, Supplier<T> action) {
        String key = keyOf(baseWorldId, layerDataId);
        if (isHeld(key)) {
            return action.get();
        }
        return new WaitingLock(
                        lockService, TTL, MAX_WAIT, "The layer is being written by someone else, try again later")
                .call(key, () -> hold(key, action));
    }

    /**
     * Run the action unless someone else is writing.
     *
     * @return false if it was not run
     */
    boolean tryRun(String baseWorldId, String layerDataId, Runnable action) {
        String key = keyOf(baseWorldId, layerDataId);
        if (isHeld(key)) {
            action.run();
            return true;
        }
        String token = lockService.acquireGenericLock(key, TTL);
        if (token == null) {
            return false;
        }
        try {
            return hold(key, () -> {
                action.run();
                return true;
            });
        } finally {
            lockService.releaseGenericLock(key, token);
        }
    }

    private boolean isHeld(String key) {
        boolean held = heldKeys.get().contains(key);
        removeIfEmpty();
        return held;
    }

    private <T> T hold(String key, Supplier<T> action) {
        heldKeys.get().add(key);
        try {
            return action.get();
        } finally {
            heldKeys.get().remove(key);
            removeIfEmpty();
        }
    }

    /** Threads are reused, nothing should be left at them. */
    private void removeIfEmpty() {
        if (heldKeys.get().isEmpty()) {
            heldKeys.remove();
        }
    }

    private static String keyOf(String baseWorldId, String layerDataId) {
        return "layer-write:" + baseWorldId + ":" + layerDataId;
    }
}
