package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.genesis.WaitForDirtyChunksJobExecutor;
import de.mhus.nimbus.world.shared.workflow.MethodBasedWorkflow;
import de.mhus.nimbus.world.shared.workflow.OnFailure;
import de.mhus.nimbus.world.shared.workflow.OnSuccess;
import de.mhus.nimbus.world.shared.workflow.WorkflowContext;
import de.mhus.nimbus.world.shared.workflow.WorkflowException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Draws the maps of a whole world. Waits until all changes are in the chunks, then draws the missing and the outdated
 * maps, some hexes with each job.
 *
 * <p>Parameters: epoch (default 0), all (true to draw the maps that are up to date as well).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HexMapWorkflow extends MethodBasedWorkflow {

    public static final String NAME = "hex-maps";
    public static final String EPOCH = "epoch";
    public static final String ALL = "all";

    /** A job blocks the others of the server, so it should take less than a minute. */
    static final int HEXES_PER_JOB = 5;

    private static final String WAIT = "waitForDirtyChunks";
    private static final String DRAW = "drawMaps";

    private final HexMapService mapService;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Map<String, Object> initialize(String worldId, Map<String, String> params) throws WorkflowException {
        String epoch = StringUtils.defaultIfBlank(params.get(EPOCH), "0").trim();
        if (!StringUtils.isNumeric(epoch)) {
            throw new WorkflowException((String) null, "Parameter epoch must be a number: " + epoch);
        }
        return Map.of(EPOCH, epoch, ALL, String.valueOf(Boolean.parseBoolean(params.get(ALL))));
    }

    @Override
    public void start(WorkflowContext context) throws WorkflowException {
        context.updateWorkflowStatus(WAIT);
        context.enqueueJob(WaitForDirtyChunksJobExecutor.EXECUTOR_NAME, "", null, "Wait for Dirty Chunks", Map.of());
    }

    @OnSuccess(WAIT)
    public void onChunksReady(WorkflowContext context) throws WorkflowException {
        WorldId worldId = WorldId.of(context.getWorldId())
                .orElseThrow(() -> new WorkflowException(null, "Invalid worldId: " + context.getWorldId()));
        boolean all = Boolean.parseBoolean(parameter(context, ALL));
        List<String> hexes = mapService.findStates(worldId, Integer.parseInt(parameter(context, EPOCH))).stream()
                .filter(state -> all || state.path() == null || state.outdated())
                .map(HexMapService.MapState::hex)
                .toList();
        log.info("Drawing {} maps: world={}", hexes.size(), worldId);
        HexMapPlanRecord plan = new HexMapPlanRecord(hexes);
        context.addRecord(plan);
        drawNext(context, plan, new HexMapProgressRecord(0, List.of()));
    }

    @OnSuccess(DRAW)
    public void onMapsDrawn(WorkflowContext context) throws WorkflowException {
        String failed = context.getJobResultString(HexMapJobExecutor.FAILED).orElse("");
        advance(context, Arrays.asList(StringUtils.split(failed)));
    }

    /** None of the hexes of the job could be drawn, the others still can. */
    @OnFailure(DRAW)
    public void onMapsFailed(WorkflowContext context) throws WorkflowException {
        advance(context, batch(planOf(context), progressOf(context)));
    }

    private void advance(WorkflowContext context, List<String> failed) {
        HexMapPlanRecord plan = planOf(context);
        HexMapProgressRecord progress = progressOf(context);
        List<String> allFailed = new ArrayList<>(progress.failed());
        allFailed.addAll(failed);
        int next = progress.next() + batch(plan, progress).size();
        drawNext(context, plan, new HexMapProgressRecord(next, allFailed));
    }

    private void drawNext(WorkflowContext context, HexMapPlanRecord plan, HexMapProgressRecord progress) {
        context.addRecord(progress);
        int total = plan.hexes().size();
        List<String> batch = batch(plan, progress);
        if (batch.isEmpty()) {
            finish(context, total, progress.failed());
            return;
        }
        context.updateWorkflowStatus(DRAW);
        context.enqueueJob(
                HexMapJobExecutor.EXECUTOR_NAME,
                "",
                "",
                "Maps %d-%d of %d".formatted(progress.next() + 1, progress.next() + batch.size(), total),
                Map.of(
                        HexMapJobExecutor.HEXES,
                        String.join(" ", batch),
                        HexMapJobExecutor.EPOCH,
                        parameter(context, EPOCH)));
    }

    private static void finish(WorkflowContext context, int total, List<String> failed) {
        Map<String, Object> result =
                Map.of("generated", total - failed.size(), HexMapJobExecutor.FAILED, String.join(" ", failed));
        if (total > 0 && failed.size() == total) {
            context.doFail(result);
        } else {
            context.doComplete(result);
        }
    }

    private static List<String> batch(HexMapPlanRecord plan, HexMapProgressRecord progress) {
        List<String> hexes = plan.hexes();
        return hexes.subList(progress.next(), Math.min(progress.next() + HEXES_PER_JOB, hexes.size()));
    }

    private static HexMapPlanRecord planOf(WorkflowContext context) {
        return context.getLastJournalRecord(HexMapPlanRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "Plan not found in journal"));
    }

    private static HexMapProgressRecord progressOf(WorkflowContext context) {
        return context.getLastJournalRecord(HexMapProgressRecord.class)
                .orElseThrow(() -> new WorkflowException(null, "Progress not found in journal"));
    }

    private static String parameter(WorkflowContext context, String name) {
        return String.valueOf(context.getParameters().get(name));
    }

    @Override
    public void completeWorkflow(WorkflowContext context, String status) throws WorkflowException {
        // Nothing to clean up
    }
}
