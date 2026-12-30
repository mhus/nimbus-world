package de.mhus.nimbus.world.life.logic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.LogicConditionService;
import de.mhus.nimbus.world.shared.world.LogicEffect;
import de.mhus.nimbus.world.shared.world.LogicStateExpression;
import de.mhus.nimbus.world.shared.world.WLogicRule;
import de.mhus.nimbus.world.shared.world.WLogicRuleService;
import de.mhus.nimbus.world.shared.world.WLogicStateService;
import de.mhus.nimbus.world.shared.world.WProgress;
import de.mhus.nimbus.world.shared.world.WProgressService;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class LogicMachineServiceTest {

    private static final String WORLD = "earth:town";
    private static final String INSTANCE = "earth:town::abc";

    @Mock
    private WProgressService progressService;

    @Mock
    private WLogicRuleService ruleService;

    @Mock
    private WLogicStateService stateService;

    @Mock
    private WorldRedisLockService lockService;

    @Mock
    private WWorldInstanceService instanceService;

    @Mock
    private LogicMetricsService metricsService;

    @Mock
    private QuestAnnouncer questAnnouncer;

    @Mock
    private LogicEffectHandler blockHandler;

    private final List<WLogicRule> rules = new ArrayList<>();
    private Map<String, Object> progress;
    private LogicMachineService service;

    @BeforeEach
    void setUp() {
        when(blockHandler.getType()).thenReturn("block_status");
        lenient().when(blockHandler.execute(any(), any())).thenReturn(Set.of());
        LogicEffectRegistry registry = new LogicEffectRegistry(List.of(new LogicStateUpdateHandler(), blockHandler));
        registry.init();
        service = new LogicMachineService(
                progressService,
                ruleService,
                stateService,
                new LogicConditionService(progressService, ruleService, stateService),
                registry,
                new LogicSpelService(),
                lockService,
                instanceService,
                metricsService,
                questAnnouncer);
        ReflectionTestUtils.setField(service, "maxExecutionDepth", 10);

        lenient().when(lockService.acquireGenericLock(anyString(), any())).thenReturn("token");
        lenient().when(stateService.findDefaults(WORLD)).thenReturn(Map.of());
        lenient().when(stateService.findByWorldIdAndName(any(), any())).thenReturn(Optional.empty());
        lenient()
                .when(progressService.findByWorldIdAndPlayerIdAndTypeAndQuest(eq(INSTANCE), any(), any(), isNull()))
                .thenAnswer(call -> Optional.ofNullable(progress)
                        .map(data -> WProgress.builder().progressData(data).build()));
        lenient()
                .when(progressService.save(eq(INSTANCE), any(), any(), isNull(), any()))
                .thenAnswer(call -> {
                    progress = call.getArgument(4);
                    return null;
                });
        lenient()
                .when(ruleService.findAffectedRules(eq(WORLD), anyList(), anyInt()))
                .thenAnswer(call ->
                        new ArrayList<>(rules.stream()
                                .filter(rule -> call.<List<String>>getArgument(1).stream()
                                        .anyMatch(LogicStateExpression.keysOf(
                                                rule.getSpelCondition(), rule.getRulePackage())::contains))
                                .toList()));
    }

    @Test
    void rulesOfTheWorldWorkInItsInstances() {
        rule("state.lever == 'on'", "block_status", Map.of("blockKey", "1,2,3", "value", "open"));

        fire("state.gate.lever = 'on'");

        verify(blockHandler).execute(eq(Map.of("blockKey", "1,2,3", "value", "open")), any());
        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", "on")));
    }

    @Test
    void aStateStartsWithItsDefinedValue() {
        when(stateService.findDefaults(WORLD))
                .thenAnswer(call -> Map.of("gate", new HashMap<>(Map.<String, Object>of("lever", false))));
        rule("state.lever == true", "state_update", Map.of("solved", "true"));

        fire("state.gate.lever = !state.gate.lever");
        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", true, "solved", true)));

        fire("state.gate.lever = !state.gate.lever");
        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", false, "solved", true)));
    }

    @Test
    void anUnknownStateHasNoValue() {
        rule("!(state.lever == 'on' && state.other == 'on')", "state_update", Map.of("closed", "true"));

        fire("state.gate.lever = 'on'");

        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", "on", "closed", true)));
    }

    @Test
    void aDelayedChangeIsKeptAndTriggersRules() {
        rule("state.lever == 'on'", "state_update", Map.of("lever", "off", "delay", "1"));
        rule("state.lever == 'off'", "block_status", Map.of("blockKey", "1,2,3", "value", "closed"));

        fire("state.gate.lever = 'on'");
        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", "on")));

        verify(blockHandler, timeout(5000)).execute(eq(Map.of("blockKey", "1,2,3", "value", "closed")), any());
        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", "off")));
    }

    @Test
    void anEventWaitsForOthersOfTheWorld() {
        when(lockService.acquireGenericLock(anyString(), any()))
                .thenReturn(null)
                .thenReturn("token");

        fire("state.gate.lever = 'on'");

        assertThat(progress).isEqualTo(Map.of("gate", Map.of("lever", "on")));
    }

    @Test
    void onlyTheFirstOneTakesAStageOfAQuest() {
        LogicEvent reward = LogicEvent.builder()
                .worldId(INSTANCE)
                .eval(List.of(LogicStateExpression.assignment("key.stage", "found", "done")))
                .source("test")
                .build();
        rule("state.key.stage == 'done'", "state_update", Map.of("open", "true"));

        assertThat(service.applyEvent(reward)).isEmpty();
        fire("state.key.stage = 'found'");
        assertThat(service.applyEvent(reward)).containsExactly("key.stage");
        assertThat(service.applyEvent(reward)).isEmpty();

        assertThat(progress).isEqualTo(Map.of("key", Map.of("stage", "done"), "gate", Map.of("open", true)));
        verify(questAnnouncer, times(2)).announce(INSTANCE, Set.of("key.stage"));
        verify(questAnnouncer).announce(INSTANCE, Set.of("gate.open"));
    }

    @Test
    void anEventWithAFalseConditionChangesNothing() {
        when(stateService.findDefaults(WORLD))
                .thenAnswer(
                        call -> Map.of("hunt", new HashMap<>(Map.<String, Object>of("stage", "open", "count", 0L))));
        LogicEvent defeat = LogicEvent.builder()
                .worldId(INSTANCE)
                .condition("state.hunt.stage == 'hunt'")
                .eval(List.of("state.hunt.count = state.hunt.count + 1"))
                .build();

        assertThat(service.applyEvent(defeat)).isEmpty();
        fire("state.hunt.stage = 'hunt'");
        assertThat(service.applyEvent(defeat)).containsExactly("hunt.count");
        assertThat(service.applyEvent(defeat)).containsExactly("hunt.count");

        assertThat(progress).isEqualTo(Map.of("hunt", Map.of("stage", "hunt", "count", 2L)));
    }

    private void fire(String expression) {
        service.processEvent(LogicEvent.builder()
                .worldId(INSTANCE)
                .eval(List.of(expression))
                .source("test")
                .build());
    }

    private void rule(String condition, String effect, Map<String, String> parameters) {
        rules.add(WLogicRule.builder()
                .worldId(WORLD)
                .name("rule" + rules.size())
                .rulePackage("gate")
                .spelCondition(condition)
                .effects(List.of(new LogicEffect(effect, parameters)))
                .build());
    }
}
