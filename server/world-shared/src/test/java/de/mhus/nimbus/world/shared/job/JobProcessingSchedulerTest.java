package de.mhus.nimbus.world.shared.job;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.utils.LocationService;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class JobProcessingSchedulerTest {

    private static final WJob JOB = WJob.builder().id("1").executor("step").build();

    @Mock
    private WJobService jobService;

    @Mock
    private JobExecutorRegistry executorRegistry;

    @Mock
    private WorldRedisLockService lockService;

    @Mock
    private JobSettings properties;

    @Mock
    private LocationService locationService;

    @InjectMocks
    private JobProcessingScheduler scheduler;

    @BeforeEach
    void setUp() {
        when(properties.isProcessingEnabled()).thenReturn(true);
        lenient().when(properties.getMaxJobsPerCycle()).thenReturn(10);
        lenient().when(executorRegistry.hasExecutor("step")).thenReturn(true);
        lenient().when(lockService.acquireGenericLock(anyString(), any())).thenReturn("token");
        ReflectionTestUtils.setField(scheduler, "idleIntervalMs", 60_000L);
    }

    @Test
    void looksAgainAtOnceAsLongAsThereAreJobs() {
        when(jobService.getPendingJobs()).thenReturn(List.of(JOB), List.of(JOB), List.of());

        for (int tick = 0; tick < 5; tick++) {
            scheduler.lookForJobs();
        }

        verify(jobService, times(2)).processJob(JOB);
        verify(jobService, times(3)).getPendingJobs();
    }

    @Test
    void waitsIfNothingCanBeProcessed() {
        when(jobService.getPendingJobs()).thenReturn(List.of(JOB));
        when(lockService.acquireGenericLock(anyString(), any())).thenReturn(null);

        scheduler.lookForJobs();
        scheduler.lookForJobs();

        verify(jobService, times(1)).getPendingJobs();
    }
}
