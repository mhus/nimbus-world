package de.mhus.nimbus.world.generator.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.generator.map.HexMapService.MapState;
import de.mhus.nimbus.world.shared.job.JobExecutionException;
import de.mhus.nimbus.world.shared.job.WJob;
import de.mhus.nimbus.world.shared.workflow.JournalRecord;
import de.mhus.nimbus.world.shared.workflow.WorkflowContext;
import de.mhus.nimbus.world.shared.workflow.WorkflowException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class HexMapWorkflowTest {

    private static final String WORLD = "earth:town";
    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

    private final HexMapService mapService = mock(HexMapService.class);
    private final HexMapWorkflow workflow = new HexMapWorkflow(mapService);
    private final WorkflowContext context = mock(WorkflowContext.class);
    private final List<JournalRecord> journal = new ArrayList<>();
    private final List<Map<String, String>> jobs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(context.getWorldId()).thenReturn(WORLD);
        when(context.getJobResultString("failed")).thenReturn(Optional.of(""));
        doAnswer(call -> journal.add(call.getArgument(0))).when(context).addRecord(any());
        when(context.getLastJournalRecord(HexMapPlanRecord.class)).thenAnswer(call -> last(HexMapPlanRecord.class));
        when(context.getLastJournalRecord(HexMapProgressRecord.class))
                .thenAnswer(call -> last(HexMapProgressRecord.class));
        doAnswer(call -> jobs.add(call.getArgument(4))).when(context).enqueueJob(any(), any(), any(), any(), any());
    }

    @Test
    void drawsOnlyMissingAndOutdatedMaps() {
        start(Map.of("epoch", "2"), state("0;0", true, false), state("1;0", false, false), state("2;0", true, true));

        assertThat(jobs).containsExactly(Map.of("hexes", "1;0 2;0", "epoch", "2"));
    }

    @Test
    void drawsAllMapsOnRequest() {
        start(Map.of("all", "true"), state("0;0", true, false), state("1;0", false, false));

        assertThat(jobs).containsExactly(Map.of("hexes", "0;0 1;0", "epoch", "0"));
    }

    @Test
    void goesOnAfterFailuresAndReportsThem() {
        MapState[] states = new MapState[12];
        for (int q = 0; q < states.length; q++) {
            states[q] = state(q + ";0", false, false);
        }
        start(Map.of(), states);

        workflow.onMapsFailed(context);
        when(context.getJobResultString("failed")).thenReturn(Optional.of("7;0"));
        workflow.onMapsDrawn(context);
        assertThat(jobs)
                .extracting(job -> job.get("hexes"))
                .containsExactly("0;0 1;0 2;0 3;0 4;0", "5;0 6;0 7;0 8;0 9;0", "10;0 11;0");

        when(context.getJobResultString("failed")).thenReturn(Optional.of(""));
        workflow.onMapsDrawn(context);
        assertThat(jobs).hasSize(3);
        verify(context).doComplete(Map.<String, Object>of("generated", 6, "failed", "0;0 1;0 2;0 3;0 4;0 7;0"));
    }

    @Test
    void isDoneWithoutAnythingToDraw() {
        start(Map.of(), state("0;0", true, false));

        assertThat(jobs).isEmpty();
        verify(context).doComplete(Map.<String, Object>of("generated", 0, "failed", ""));
    }

    @Test
    void refusesAnInvalidEpoch() {
        assertThatThrownBy(() -> workflow.initialize(WORLD, Map.of("epoch", "x")))
                .isInstanceOf(WorkflowException.class);
    }

    @Test
    void aJobDrawsTheOtherHexesIfOneFails() throws JobExecutionException {
        HexMapJobExecutor executor = new HexMapJobExecutor(mapService, new JsonMapper());
        when(mapService.generate(any(), any(), anyInt()))
                .thenThrow(new IllegalArgumentException("no hex"))
                .thenReturn(null);

        assertThat(executor.execute(job("0;0 -9;1")).toString()).contains("\"generated\":1", "\"failed\":\"0;0\"");
        assertThatThrownBy(() -> executor.execute(job("0,0"))).isInstanceOf(JobExecutionException.class);
        assertThatThrownBy(() -> executor.execute(job(" "))).isInstanceOf(JobExecutionException.class);
    }

    private static WJob job(String hexes) {
        return WJob.builder().worldId(WORLD).parameters(Map.of("hexes", hexes)).build();
    }

    private void start(Map<String, String> parameters, MapState... states) {
        when(mapService.findStates(any(), anyInt())).thenReturn(List.of(states));
        when(context.getParameters()).thenReturn(workflow.initialize(WORLD, parameters));
        workflow.onChunksReady(context);
    }

    private static MapState state(String hex, boolean exists, boolean outdated) {
        return new MapState(hex, exists ? "w:map/x.png" : null, exists ? NOW : null, outdated);
    }

    private <T> Optional<T> last(Class<T> type) {
        return journal.stream().filter(type::isInstance).map(type::cast).reduce((first, second) -> second);
    }
}
