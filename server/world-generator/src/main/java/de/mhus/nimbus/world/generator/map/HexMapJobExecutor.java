package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.job.JobExecutionException;
import de.mhus.nimbus.world.shared.job.JobExecutor;
import de.mhus.nimbus.world.shared.job.WJob;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/** Draws the map of one hex. Parameters: q and r of the hex, epoch (default 0). */
@Component
@RequiredArgsConstructor
public class HexMapJobExecutor implements JobExecutor {

    private static final String EXECUTOR_NAME = "hex-map";

    private final HexMapService mapService;

    @Override
    public String getExecutorName() {
        return EXECUTOR_NAME;
    }

    @Override
    public JobResult execute(WJob job) throws JobExecutionException {
        WorldId worldId = WorldId.of(job.getWorldId())
                .orElseThrow(() -> new JobExecutionException("Invalid worldId: " + job.getWorldId()));
        HexVector2 position = HexVector2.builder()
                .q(number(job, "q", null))
                .r(number(job, "r", null))
                .build();
        try {
            return JobResult.success(mapService
                    .generate(worldId, position, number(job, "epoch", 0))
                    .toString());
        } catch (IllegalArgumentException e) {
            throw new JobExecutionException(e.getMessage(), e);
        }
    }

    private static int number(WJob job, String name, Integer defaultValue) throws JobExecutionException {
        String value = job.getParameters().get(name);
        if (StringUtils.isBlank(value) && defaultValue != null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(StringUtils.trimToEmpty(value));
        } catch (NumberFormatException e) {
            throw new JobExecutionException("Parameter " + name + " must be a number: " + value, e);
        }
    }
}
