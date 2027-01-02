package de.mhus.nimbus.world.control.dialog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.redis.WaitingLock;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class DialogLockTest {

    private final WorldRedisLockService lockService = mock(WorldRedisLockService.class);
    private final DialogLock lock = new DialogLock(lockService);
    private final AtomicInteger calls = new AtomicInteger();

    @Test
    void aSecondStepAtTheSameTimeIsRefused() {
        when(lockService.acquireGenericLock(eq("dialog:lease"), any())).thenReturn(null);

        assertThatThrownBy(() -> lock.step("lease", calls::incrementAndGet))
                .isInstanceOf(WaitingLock.BusyException.class);

        assertThat(calls).hasValue(0);
    }

    @Test
    void readingWaitsForTheRunningStep() {
        when(lockService.acquireGenericLock(eq("dialog:lease"), any())).thenReturn(null, "token");

        assertThat(lock.read("lease", calls::incrementAndGet)).isEqualTo(1);

        verify(lockService).releaseGenericLock("dialog:lease", "token");
    }
}
