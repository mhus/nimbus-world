package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LayerWriteLockTest {

    private static final String WORLD = "earth:town";
    private static final String HOUSES = "layer-write:earth:town:houses";

    private final WorldRedisLockService lockService = mock(WorldRedisLockService.class);
    private final LayerWriteLock lock = new LayerWriteLock(lockService);

    @BeforeEach
    void setUp() {
        // Free once, like a lock nobody has released yet
        when(lockService.acquireGenericLock(eq(HOUSES), any())).thenReturn("token", (String) null);
    }

    @Test
    void whoHasTheLockCanTakeItAgain() {
        AtomicBoolean inner = new AtomicBoolean();

        String result = lock.call(WORLD, "houses", () -> {
            assertThat(lock.tryRun(WORLD, "houses", () -> inner.set(true))).isTrue();
            String value = lock.call(WORLD, "houses", () -> "done");
            verify(lockService, never()).releaseGenericLock(any(), any());
            return value;
        });

        assertThat(result).isEqualTo("done");
        assertThat(inner).isTrue();
        verify(lockService, times(1)).acquireGenericLock(any(), any());
        verify(lockService).releaseGenericLock(HOUSES, "token");
    }

    @Test
    void stepsOfTheSchedulerAreCoveredByItsLock() {
        assertThat(lock.tryRun(WORLD, "houses", () -> lock.call(WORLD, "houses", () -> null)))
                .isTrue();

        verify(lockService, times(1)).acquireGenericLock(any(), any());
    }

    @Test
    void anotherThreadHasToWait() {
        lock.call(WORLD, "houses", () -> {
            assertThat(CompletableFuture.supplyAsync(() -> lock.tryRun(WORLD, "houses", () -> {}))
                            .join())
                    .isFalse();
            return null;
        });
    }

    @Test
    void theLockIsGoneAfterAFailure() {
        assertThatThrownBy(() -> lock.call(WORLD, "houses", () -> {
                    throw new IllegalArgumentException("broken");
                }))
                .isInstanceOf(IllegalArgumentException.class);

        verify(lockService).releaseGenericLock(HOUSES, "token");
        assertThat(lock.tryRun(WORLD, "houses", () -> {})).isFalse();
    }
}
