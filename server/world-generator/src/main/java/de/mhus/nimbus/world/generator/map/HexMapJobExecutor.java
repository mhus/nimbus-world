package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.job.JobExecutionException;
import de.mhus.nimbus.world.shared.job.JobExecutor;
import de.mhus.nimbus.world.shared.job.WJob;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Draws the maps of some hexes. A hex that cannot be drawn does not stop the others. Parameters: hexes like '0;0 -9;1',
 * epoch (default 0).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class HexMapJobExecutor implements JobExecutor {

    public static final String EXECUTOR_NAME = "hex-map";
    public static final String HEXES = "hexes";
    public static final String EPOCH = "epoch";

    /** Hexes of the job result that could not be drawn */
    static final String FAILED = "failed";

    private static final Pattern HEX = Pattern.compile("(-?\\d{1,6});(-?\\d{1,6})");

    private final HexMapService mapService;
    private final ObjectMapper objectMapper;

    record Result(int generated, String failed) {}

    @Override
    public String getExecutorName() {
        return EXECUTOR_NAME;
    }

    @Override
    public JobResult execute(WJob job) throws JobExecutionException {
        WorldId worldId = WorldId.of(job.getWorldId())
                .orElseThrow(() -> new JobExecutionException("Invalid worldId: " + job.getWorldId()));
        List<HexVector2> hexes = parseHexes(job.getParameters().get(HEXES));
        int epoch = parseEpoch(job.getParameters().get(EPOCH));
        List<String> failed = new ArrayList<>();
        for (HexVector2 hex : hexes) {
            try {
                mapService.generate(worldId, hex, epoch);
            } catch (RuntimeException e) {
                log.error("Map of hex {};{} failed: world={}", hex.getQ(), hex.getR(), worldId, e);
                failed.add(hex.getQ() + ";" + hex.getR());
            }
        }
        if (failed.size() == hexes.size()) {
            throw new JobExecutionException("No map could be drawn: " + String.join(" ", failed));
        }
        return JobResult.success(
                objectMapper.writeValueAsString(new Result(hexes.size() - failed.size(), String.join(" ", failed))));
    }

    private static List<HexVector2> parseHexes(String value) throws JobExecutionException {
        List<HexVector2> hexes = new ArrayList<>();
        for (String hex : StringUtils.split(StringUtils.trimToEmpty(value))) {
            var matcher = HEX.matcher(hex);
            if (!matcher.matches()) {
                throw new JobExecutionException("Invalid hex, expected 'q;r': " + hex);
            }
            hexes.add(HexVector2.builder()
                    .q(Integer.parseInt(matcher.group(1)))
                    .r(Integer.parseInt(matcher.group(2)))
                    .build());
        }
        if (hexes.isEmpty()) {
            throw new JobExecutionException("Parameter " + HEXES + " is required, e.g. '0;0 -9;1'");
        }
        return hexes;
    }

    private static int parseEpoch(String value) throws JobExecutionException {
        try {
            return StringUtils.isBlank(value) ? 0 : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new JobExecutionException("Parameter " + EPOCH + " must be a number: " + value, e);
        }
    }
}
