package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WLogicRuleServiceTest {

    @Test
    void aRuleIsTriggeredByItsConditionButNotByItsOwnEffects() {
        WLogicRule rule = WLogicRule.builder()
                .rulePackage("shrine")
                .spelCondition("state.lever == 'on' && state.quest.started == true")
                .effects(List.of(LogicEffect.builder()
                        .type("state_update")
                        .parameters(Map.of("open", "true"))
                        .build()))
                .build();

        assertThat(WLogicRuleService.computeAffected(rule)).containsExactlyInAnyOrder("shrine.lever", "quest.started");
    }
}
