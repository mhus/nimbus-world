package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.world.LogicEditService.Rule;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LogicEditServiceTest {

    private static final String WORLD = "earth:town";

    private final WLogicRuleService ruleService = mock(WLogicRuleService.class);
    private final WLogicStateService stateService = mock(WLogicStateService.class);
    private final LogicEditService service =
            new LogicEditService(ruleService, stateService, mock(LogicConditionService.class));

    @Test
    void rulesTheMachineCannotExecuteAreRejected() {
        LogicEffect effect = new LogicEffect("state_update", Map.of("solved", "true"));

        assertInvalid("flags.a == 1", effect, "uses no state");
        assertInvalid("state.a ==", effect, "Invalid expression");
        assertInvalid("state.a == 1", new LogicEffect("LogicFlagUpdate", Map.of("a", "b")), "Unknown effect");
        assertInvalid("state.a == 1", new LogicEffect("block_status", Map.of("value", "open")), "blockKey");
        assertInvalid(
                "state.a == 1",
                new LogicEffect("block_status", Map.of("value", "open", "blockKey", "1, 2")),
                "blockKey is x,y,z");
        assertInvalid("state.a == 1", new LogicEffect("state_update", Map.of("delay", "3")), "needs parameters");
        assertInvalid("state.a == 1", new LogicEffect("epoch_switch", Map.of("epoch", "castle")), "is a number");
        assertInvalid("state.a == 1", new LogicEffect("play_scene", Map.of("zone", "cave")), "parameter scene");
    }

    @Test
    void aStateNeedsAPackage() {
        when(stateService.save(any())).thenAnswer(call -> call.getArgument(0));

        assertThatThrownBy(() -> service.defineState(WORLD, "lever", false, null))
                .hasMessageContaining("package.name");
        assertThat(service.defineState(WORLD, "gate.lever", false, null).defaultValue())
                .isEqualTo(false);
    }

    @Test
    void expressionsKnowTheirStates() {
        assertThat(LogicStateExpression.keysOf("state.a == 1 && state.gate.b == 2", "door"))
                .containsExactly("door.a", "gate.b");

        Map<String, Object> state = new HashMap<>();
        state.put("gate", new HashMap<>(Map.of("b", 2)));
        LogicStateExpression.declareKeys("state.gate.b == 2 && state.door.a == 1", state);
        assertThat(state.get("gate")).isEqualTo(Map.of("b", 2));
        assertThat((Map<?, ?>) state.get("door"))
                .hasSize(1)
                .satisfies(door -> assertThat(door.containsKey("a")).isTrue());
    }

    @Test
    void aRuleCanWorkInSeveralEpochs() {
        when(ruleService.save(any())).thenAnswer(call -> call.getArgument(0));

        assertThat(service.saveRule(WORLD, rule(List.of(0, 1, 2)), null).epoches())
                .containsExactly(0, 1, 2);
        assertThat(service.saveRule(WORLD, rule(null), 1).epoches()).containsExactly(1);
    }

    @Test
    void anOldRuleOnlyMovesToOtherEpochsIfTheyAreGiven() {
        when(ruleService.save(any())).thenAnswer(call -> call.getArgument(0));
        when(ruleService.findByWorldIdAndName(WORLD, "rule"))
                .thenReturn(Optional.of(WLogicRule.builder()
                        .worldId(WORLD)
                        .name("rule")
                        .epoches(List.of(0))
                        .build()));

        assertThatThrownBy(() -> service.saveRule(WORLD, rule(null), 1)).hasMessageContaining("[0]");
        assertThat(service.saveRule(WORLD, rule(List.of(0, 1)), null).epoches()).containsExactly(0, 1);
    }

    private static Rule rule(List<Integer> epoches) {
        LogicEffect effect = new LogicEffect("state_update", Map.of("solved", "true"));
        return new Rule("rule", null, null, "state.a == 1", List.of(effect), null, null, null, epoches);
    }

    private void assertInvalid(String condition, LogicEffect effect, String message) {
        assertThatThrownBy(() -> service.saveRule(
                        WORLD, new Rule("rule", null, null, condition, List.of(effect), null, null, null, null), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }
}
