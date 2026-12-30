package de.mhus.nimbus.world.life.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.logic.LogicEvent;
import de.mhus.nimbus.world.life.logic.LogicMachineService;
import de.mhus.nimbus.world.shared.world.LogicTriggerService;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Defeat;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Trigger;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DefeatTriggerServiceTest {

    private static final WorldId INSTANCE = WorldId.unchecked("earth:town::abc");

    private final LogicTriggerService triggerService = mock(LogicTriggerService.class);
    private final LogicMachineService logicMachineService = mock(LogicMachineService.class);
    private final DefeatTriggerService service = new DefeatTriggerService(triggerService, logicMachineService);
    private final WEntity wolf =
            WEntity.builder().name("wolf_1").modelId("wolf").build();

    @Test
    void onlyPlayersFireTriggers() {
        service.onDefeat(INSTANCE, 0, wolf, Set.of("bear_1"));
        service.onDefeat(INSTANCE, 0, wolf, Set.of());

        verifyNoInteractions(logicMachineService);
    }

    @Test
    void aTriggerChangesStatesOfTheInstanceOnceForAllAttackers() {
        List<String> logic = List.of("state.hunt.count = state.hunt.count + 1");
        when(triggerService.findDefeated("earth:town::abc", 0, wolf))
                .thenReturn(List.of(new Trigger(
                        "t", null, null, new Defeat(null, "wolf"), "state.hunt.stage == 'hunt'", logic, null)));

        service.onDefeat(INSTANCE, 0, wolf, Set.of("@tom:tom", "@eve:eve"));

        ArgumentCaptor<LogicEvent> event = ArgumentCaptor.forClass(LogicEvent.class);
        verify(logicMachineService).processEventAsync(event.capture());
        assertThat(event.getValue().getWorldId()).isEqualTo("earth:town::abc");
        assertThat(event.getValue().getCondition()).isEqualTo("state.hunt.stage == 'hunt'");
        assertThat(event.getValue().getEval()).isEqualTo(logic);
    }
}
