package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Edits the rules and states of the Logic Machine. They belong to the world, are used by all of its instances and work
 * at once: there are no drafts of them.
 */
@Service
@RequiredArgsConstructor
public class LogicEditService {

    public static final String STATE_UPDATE = "state_update";
    public static final String BLOCK_STATUS = "block_status";
    public static final String APPLY_RULE = "apply_rule";
    public static final String EPOCH_SWITCH = "epoch_switch";
    public static final String PLAY_SCENE = "play_scene";

    /** Zone of a block in another part of the world, for block_status and play_scene. */
    public static final String PARAM_ZONE = "zone";

    /** Parameters every effect of a type needs. */
    private static final Map<String, List<String>> REQUIRED_PARAMETERS = Map.of(
            STATE_UPDATE,
            List.of(),
            BLOCK_STATUS,
            List.of("blockKey", "value"),
            APPLY_RULE,
            List.of("ruleName"),
            EPOCH_SWITCH,
            List.of("epoch"),
            PLAY_SCENE,
            List.of("scene"));

    private static final Pattern NAME = Pattern.compile("[a-zA-Z_]\\w*");
    private static final Pattern BLOCK_KEY = Pattern.compile("-?\\d+,-?\\d+,-?\\d+");
    private static final int DEFAULT_PRIORITY = 100;

    private final WLogicRuleService ruleService;
    private final WLogicStateService stateService;
    private final LogicConditionService conditionService;

    /**
     * @param rulePackage package of the states the rule names without one, null for the default one
     * @param condition   expression over states, null for a rule that only others apply
     * @param enabled     null for true
     * @param priority    lower ones first, null for 100
     * @param affected    states that trigger the rule, derived from the rest
     * @param epoches     epochs the rule works in, null to keep them
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(
            String name,
            String rulePackage,
            String description,
            String condition,
            List<LogicEffect> effects,
            Boolean enabled,
            Integer priority,
            List<String> affected,
            List<Integer> epoches) {}

    /**
     * @param name         package.name
     * @param defaultValue value until something changes the state
     * @param value        current value in the given instance
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(String name, Object defaultValue, String description, Object value) {}

    /**
     * Create a rule or replace the one with the same name.
     *
     * @param epoch the only epoch of a new rule, an old one has to belong to it. Not used if the rule names its epochs
     * @throws IllegalArgumentException if the machine could not execute it
     */
    public Rule saveRule(String worldId, Rule rule, Integer epoch) {
        validate(rule);
        String mainWorldId = mainWorldId(worldId);
        boolean ownEpoches = rule.epoches() != null && !rule.epoches().isEmpty();
        int ruleEpoch = epoch == null ? 0 : epoch;
        WLogicRule stored = ruleService
                .findByWorldIdAndName(mainWorldId, rule.name())
                .orElseGet(() -> WLogicRule.builder()
                        .worldId(mainWorldId)
                        .name(rule.name())
                        .epoches(new ArrayList<>(List.of(ruleEpoch)))
                        .build());
        if (ownEpoches) {
            stored.setEpoches(new ArrayList<>(rule.epoches()));
        } else if (stored.getEpoches() == null || !stored.getEpoches().contains(ruleEpoch)) {
            throw new IllegalArgumentException("Rule " + rule.name() + " belongs to the epochs " + stored.getEpoches()
                    + ", use another name or pass all its epochs");
        }
        stored.setRulePackage(StringUtils.trimToNull(rule.rulePackage()));
        stored.setDescription(rule.description());
        stored.setSpelCondition(rule.condition());
        stored.setEffects(rule.effects());
        stored.setEnabled(!Boolean.FALSE.equals(rule.enabled()));
        stored.setPriority(rule.priority() == null ? DEFAULT_PRIORITY : rule.priority());
        return toRule(ruleService.save(stored));
    }

    /** @param rulePackage null for all */
    public List<Rule> listRules(String worldId, String rulePackage, Integer epoch) {
        return ruleService.findByWorldId(mainWorldId(worldId)).stream()
                .filter(rule -> epoch == null
                        || rule.getEpoches() != null && rule.getEpoches().contains(epoch))
                .filter(rule ->
                        StringUtils.isBlank(rulePackage) || rulePackage.equals(LogicStateExpression.packageOf(rule)))
                .map(LogicEditService::toRule)
                .toList();
    }

    /** @throws IllegalArgumentException if there is no such rule */
    public void deleteRule(String worldId, String name) {
        ruleService.delete(requireRule(worldId, name).getId());
    }

    /** Delete all rules and state definitions of a package. */
    public int deletePackage(String worldId, String rulePackage) {
        String mainWorldId = mainWorldId(worldId);
        List<WLogicRule> rules = ruleService.findByWorldId(mainWorldId).stream()
                .filter(rule -> rulePackage.equals(LogicStateExpression.packageOf(rule)))
                .toList();
        List<WLogicStateDef> states = stateService.findByWorldId(mainWorldId).stream()
                .filter(state -> state.getName().startsWith(rulePackage + "."))
                .toList();
        rules.forEach(rule -> ruleService.delete(rule.getId()));
        states.forEach(stateService::delete);
        return rules.size() + states.size();
    }

    /**
     * Define a state with the value it has until something changes it.
     *
     * @param name package.name
     */
    public State defineState(String worldId, String name, Object defaultValue, String description) {
        String[] parts = name.split("\\.", -1);
        if (parts.length != 2
                || !NAME.matcher(parts[0]).matches()
                || !NAME.matcher(parts[1]).matches()) {
            throw new IllegalArgumentException("Name of a state is package.name, e.g. gate.lever, not " + name);
        }
        String mainWorldId = mainWorldId(worldId);
        WLogicStateDef state = stateService
                .findByWorldIdAndName(mainWorldId, name)
                .orElseGet(() ->
                        WLogicStateDef.builder().worldId(mainWorldId).name(name).build());
        state.setDefaultValue(defaultValue);
        state.setType(
                defaultValue instanceof Boolean ? "boolean" : defaultValue instanceof Long ? "integer" : "string");
        state.setDescription(description);
        state.setAutoCreated(false);
        WLogicStateDef saved = stateService.save(state);
        return new State(saved.getName(), saved.getDefaultValue(), saved.getDescription(), null);
    }

    /** States of a world, with their current values if the world is an instance. */
    public List<State> listStates(String worldId, String rulePackage) {
        WorldId world = worldIdOf(worldId);
        Map<String, Object> values = world.isInstance() ? conditionService.loadState(world.getId()) : Map.of();
        return stateService.findByWorldId(world.toMainWorld().getId()).stream()
                .filter(state ->
                        StringUtils.isBlank(rulePackage) || state.getName().startsWith(rulePackage + "."))
                .map(state -> new State(
                        state.getName(),
                        state.getDefaultValue(),
                        state.getDescription(),
                        valueOf(values, state.getName())))
                .toList();
    }

    /**
     * Try a rule with the given states, nothing is changed.
     *
     * @param states values by package.name
     */
    public Map<String, Object> simulate(String worldId, String name, Map<String, String> states) {
        Map<String, Object> state = new HashMap<>();
        states.forEach((key, value) -> {
            String expression = "state." + key;
            LogicStateExpression.declareKeys(expression, state);
            setValue(state, key, LogicStateExpression.parseValue(value));
        });
        return conditionService.simulate(requireRule(worldId, name).getId(), state);
    }

    @SuppressWarnings("unchecked")
    private static void setValue(Map<String, Object> state, String key, Object value) {
        String[] parts = key.split("\\.", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("Name of a state is package.name, not " + key);
        }
        ((Map<String, Object>) state.get(parts[0])).put(parts[1], value);
    }

    private static Object valueOf(Map<String, Object> values, String name) {
        String[] parts = name.split("\\.", 2);
        return values.get(parts[0]) instanceof Map<?, ?> map ? map.get(parts[1]) : null;
    }

    private static void validate(Rule rule) {
        if (StringUtils.isBlank(rule.name())) {
            throw new IllegalArgumentException("A rule needs a name");
        }
        if (StringUtils.isNotBlank(rule.rulePackage())
                && !NAME.matcher(rule.rulePackage()).matches()) {
            throw new IllegalArgumentException("Package " + rule.rulePackage() + " must be letters, digits and _ only");
        }
        if (StringUtils.isNotBlank(rule.condition())) {
            if (LogicStateExpression.keysOf(rule.condition(), LogicStateExpression.packageOf(rule.rulePackage()))
                    .isEmpty()) {
                throw new IllegalArgumentException(
                        "The condition uses no state, e.g. state.lever == 'on': " + rule.condition());
            }
            LogicStateExpression.requireValid(rule.condition());
        }
        if (rule.effects() == null || rule.effects().isEmpty()) {
            throw new IllegalArgumentException("A rule needs at least one effect");
        }
        rule.effects().forEach(LogicEditService::validate);
    }

    private static void validate(LogicEffect effect) {
        List<String> required = Optional.ofNullable(effect.getType())
                .map(REQUIRED_PARAMETERS::get)
                .orElseThrow(() -> new IllegalArgumentException("Unknown effect " + effect.getType() + ", use one of "
                        + REQUIRED_PARAMETERS.keySet().stream().sorted().toList()));
        Map<String, String> parameters = effect.handlerParameters();
        for (String name : required) {
            if (StringUtils.isBlank(parameters.get(name))) {
                throw new IllegalArgumentException("Effect " + effect.getType() + " needs the parameter " + name);
            }
        }
        if (parameters.isEmpty()) {
            throw new IllegalArgumentException("Effect " + effect.getType() + " needs parameters");
        }
        if (BLOCK_STATUS.equals(effect.getType())
                && !BLOCK_KEY.matcher(parameters.get("blockKey")).matches()) {
            throw new IllegalArgumentException("The blockKey is x,y,z, not " + parameters.get("blockKey"));
        }
        if (EPOCH_SWITCH.equals(effect.getType()) && !StringUtils.isNumeric(parameters.get("epoch"))) {
            throw new IllegalArgumentException("The epoch is a number, not " + parameters.get("epoch"));
        }
    }

    private WLogicRule requireRule(String worldId, String name) {
        return ruleService
                .findByWorldIdAndName(mainWorldId(worldId), name)
                .orElseThrow(() -> new IllegalArgumentException("Rule not found: " + name));
    }

    private static Rule toRule(WLogicRule rule) {
        return new Rule(
                rule.getName(),
                rule.getRulePackage(),
                rule.getDescription(),
                rule.getSpelCondition(),
                rule.getEffects(),
                rule.isEnabled(),
                rule.getPriority(),
                rule.getAffected(),
                rule.getEpoches());
    }

    private static String mainWorldId(String worldId) {
        return worldIdOf(worldId).toMainWorld().getId();
    }

    private static WorldId worldIdOf(String worldId) {
        return WorldId.of(worldId).orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId));
    }
}
