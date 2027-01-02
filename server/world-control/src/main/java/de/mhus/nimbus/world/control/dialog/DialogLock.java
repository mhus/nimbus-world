package de.mhus.nimbus.world.control.dialog;

import de.mhus.nimbus.world.shared.redis.WaitingLock;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * A dialog does one step after the other. Two requests at the same time would both start from the same node and both
 * get what it gives.
 */
@Service
@RequiredArgsConstructor
public class DialogLock {

    /** The answers of an AI take a while */
    private static final Duration TTL = Duration.ofMinutes(3);

    private static final Duration MAX_WAIT = Duration.ofSeconds(20);
    private static final String KEY = "dialog:";
    private static final String BUSY = "The dialog is still busy with the last request";

    private final WorldRedisLockService lockService;

    /** Wait for the running step, then the action sees its result. */
    public <T> T read(String leaseId, Supplier<T> action) {
        return call(leaseId, MAX_WAIT, action);
    }

    /**
     * The player has chosen in the node that is shown, after the running step this would mean something else.
     *
     * @throws WaitingLock.BusyException if there is a running step
     */
    public <T> T step(String leaseId, Supplier<T> action) {
        return call(leaseId, Duration.ZERO, action);
    }

    private <T> T call(String leaseId, Duration maxWait, Supplier<T> action) {
        return new WaitingLock(lockService, TTL, maxWait, BUSY).call(KEY + leaseId, action);
    }
}
