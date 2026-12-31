package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.dto.LogicEffectRequest;
import de.mhus.nimbus.world.generator.mcp.dto.PositionRequest;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.SwitchService;
import de.mhus.nimbus.world.shared.world.LogicEditService;
import de.mhus.nimbus.world.shared.world.LogicEffect;
import de.mhus.nimbus.world.shared.world.LogicStateExpression;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Rules and states of the Logic Machine and the switches that use them. */
@Component
@RequiredArgsConstructor
public class LogicTools implements McpToolBean {

    private static final String WORLD = "World, e.g. 'ymir:Mist'";
    private static final String EPOCH = "Epoch, default 0";

    private final LogicEditService logicEditService;
    private final SwitchService switchService;

    @Tool(
            name = "switch_connect",
            description =
                    "Connect switches with doors, windows or gates: creates the states and rules and drafts the blocks. Doors must be openable already (openable_set). The rules work at once, the blocks after draft_commit of the returned layers. A connection with the same name is replaced.")
    public SwitchService.Connection connect(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Name of the connection, becomes the package of its states and rules") String name,
            @ToolParam(description = "Blocks that become switches, e.g. levers or buttons")
                    List<PositionRequest> switches,
            @ToolParam(description = "Doors, one half is enough") List<PositionRequest> doors,
            @ToolParam(description = "true if one switch is enough, default all have to be on", required = false)
                    Boolean any,
            @ToolParam(description = "true if players can open the doors by hand too, default false", required = false)
                    Boolean byHand,
            @ToolParam(
                            description = "Seconds until the switches go off and the doors close, default never",
                            required = false)
                    Integer resetAfter,
            @ToolParam(description = "Block type the switches look like while they are on", required = false)
                    String onType,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return switchService.connect(
                worldId,
                name,
                toPositions(switches),
                toPositions(doors),
                new SwitchService.Options(Boolean.TRUE.equals(any), Boolean.TRUE.equals(byHand), resetAfter, onType),
                epoch);
    }

    @Tool(
            name = "logic_rule_save",
            description =
                    "Create or replace a rule of the Logic Machine. Whenever a state in its condition changes and the condition is true, its effects are executed. Works at once in all instances.")
    public LogicEditService.Rule saveRule(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Unique name of the rule") String name,
            @ToolParam(description = "Package of the states, default 'default'", required = false) String rulePackage,
            @ToolParam(
                            description =
                                    "SpEL expression over states, e.g. \"state.lever == 'on' && state.other.solved == true\". Without a package it is the one of the rule")
                    String condition,
            List<LogicEffectRequest> effects,
            @ToolParam(description = "Description", required = false) String description,
            @ToolParam(description = "Lower ones first, default 100", required = false) Integer priority,
            @ToolParam(description = "Default true", required = false) Boolean enabled,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(
                            description =
                                    "All epochs the rule works in instead of epoch, e.g. [0,1,2]. Replaces those of an existing rule",
                            required = false)
                    List<Integer> epoches) {
        return logicEditService.saveRule(
                worldId,
                new LogicEditService.Rule(
                        name,
                        rulePackage,
                        description,
                        condition,
                        effects.stream()
                                .map(effect -> new LogicEffect(effect.type(), effect.parameters()))
                                .toList(),
                        enabled,
                        priority,
                        null,
                        epoches),
                epoch);
    }

    @Tool(name = "logic_rule_list", description = "List the rules of the Logic Machine of a world.")
    public List<LogicEditService.Rule> listRules(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Only this package", required = false) String rulePackage,
            @ToolParam(description = "Only this epoch", required = false) Integer epoch) {
        return logicEditService.listRules(worldId, rulePackage, epoch);
    }

    @Tool(
            name = "logic_rule_simulate",
            description =
                    "Try a rule with given states: shows whether its condition is true and which states change. Nothing is changed.")
    public Map<String, Object> simulate(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Name of the rule") String name,
            @ToolParam(description = "Values by package.name, e.g. {\"gate.switch1\":\"on\"}")
                    Map<String, String> states) {
        return logicEditService.simulate(worldId, name, states);
    }

    @Tool(name = "logic_rule_delete", description = "Delete a rule of the Logic Machine.")
    public Map<String, Object> deleteRule(
            @ToolParam(description = WORLD) String worldId, @ToolParam(description = "Name of the rule") String name) {
        logicEditService.deleteRule(worldId, name);
        return Map.of("deleted", name);
    }

    @Tool(
            name = "logic_package_delete",
            description =
                    "Delete all rules and states of a package, e.g. a connection of switch_connect. The blocks keep their server info, remove it with remove_server_info.")
    public Map<String, Object> deletePackage(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Name of the package") String rulePackage) {
        return Map.of("deleted", logicEditService.deletePackage(worldId, rulePackage));
    }

    @Tool(
            name = "logic_state_define",
            description = "Define a state of the Logic Machine with the value it has until something changes it.")
    public LogicEditService.State defineState(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "package.name, e.g. gate.solved") String name,
            @ToolParam(description = "true, false, a number or a text") String defaultValue,
            @ToolParam(description = "Description", required = false) String description) {
        return logicEditService.defineState(worldId, name, LogicStateExpression.parseValue(defaultValue), description);
    }

    @Tool(
            name = "logic_state_list",
            description =
                    "List the states of the Logic Machine. With the worldId of an instance, e.g. from the active players, with their current values.")
    public List<LogicEditService.State> listStates(
            @ToolParam(description = "World or instance") String worldId,
            @ToolParam(description = "Only this package", required = false) String rulePackage) {
        return logicEditService.listStates(worldId, rulePackage);
    }

    private static List<BlockPosition> toPositions(List<PositionRequest> positions) {
        return positions.stream()
                .map(position -> new BlockPosition(position.x(), position.y(), position.z()))
                .toList();
    }
}
