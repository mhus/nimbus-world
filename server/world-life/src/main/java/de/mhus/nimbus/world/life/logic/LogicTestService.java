package de.mhus.nimbus.world.life.logic;

import de.mhus.nimbus.world.shared.world.LogicConditionService;
import de.mhus.nimbus.world.shared.world.LogicStateExpression;
import de.mhus.nimbus.world.shared.world.WLogicRule;
import de.mhus.nimbus.world.shared.world.WLogicRuleService;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Service for testing Logic Machine rules in world-life.
 * Delegates test/simulate to LogicConditionService (world-shared).
 * Execute runs locally with full pipeline (locking, effects, cascade).
 */
@Service
@RequiredArgsConstructor
@Slf4j
// PMD: this is a runtime service for logic rule testing, not a unit test class
@SuppressWarnings("PMD.UnitTestShouldUseTestAnnotation")
public class LogicTestService {

    private final WLogicRuleService ruleService;
    private final LogicConditionService conditionService;
    private final LogicMachineService logicMachineService;

    public Map<String, Object> testCondition(String worldId, String ruleId, Map<String, Object> inlineData) {
        return conditionService.testCondition(worldId, ruleId, inlineData);
    }

    public Map<String, Object> simulate(String ruleId, Map<String, Object> flags) {
        return conditionService.simulate(ruleId, flags);
    }

    public Map<String, Object> execute(String worldId, String ruleId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", "execute");
        result.put("worldId", worldId);

        try {
            WLogicRule rule = ruleService.findById(ruleId).orElse(null);
            if (rule == null) {
                result.put("error", "Rule not found: " + ruleId);
                return result;
            }
            result.put("ruleName", rule.getName());

            String rulePackage = LogicStateExpression.packageOf(rule);

            // Snapshot before
            Map<String, Object> flagsBefore = conditionService.loadState(worldId);
            result.put("flagsBefore", flagsBefore);

            // Check condition
            String resolvedCondition = LogicStateExpression.qualify(rule.getSpelCondition(), rulePackage);
            boolean conditionResult = conditionService.checkCondition(worldId, resolvedCondition);
            result.put("conditionResult", conditionResult);

            if (!conditionResult) {
                result.put("executed", false);
                result.put("reason", "Condition not met");
                return result;
            }

            // Execute with full pipeline
            logicMachineService.executeRuleDirectly(worldId, rule);

            // Snapshot after
            result.put("flagsAfter", conditionService.loadState(worldId));
            result.put("executed", true);

        } catch (Exception e) {
            result.put("error", e.getMessage());
        }
        return result;
    }
}
