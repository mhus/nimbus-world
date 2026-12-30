package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.LogicEditService;
import de.mhus.nimbus.world.shared.world.LogicEditService.Rule;
import de.mhus.nimbus.world.shared.world.LogicEffect;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Connects switches with doors. The blocks of the switches and doors are drafts, the states and rules of the Logic
 * Machine that connect them work at once.
 */
@Service
@RequiredArgsConstructor
public class SwitchService {

    private static final String ON = "on";
    private static final String OFF = "off";
    private static final String OPEN_RULE = "_open";
    private static final String CLOSE_RULE = "_close";
    private static final Pattern NAME = Pattern.compile("[a-zA-Z_]\\w*");

    private final VisibleBlockService blockService;
    private final WBlockTypeService blockTypeService;
    private final LogicEditService logicService;

    /**
     * @param any        true if one switch is enough, otherwise all have to be on
     * @param byHand     true if players can open the doors without a switch too
     * @param resetAfter seconds until the switches go off by themselves, null for never
     * @param onType     block type the switches look like while they are on, null to keep their look
     */
    public record Options(boolean any, boolean byHand, Integer resetAfter, String onType) {}

    /**
     * @param visible true if the switches look different while they are on
     * @param layers  layers with drafts to commit
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Connection(String name, boolean visible, List<String> layers, List<Rule> rules) {}

    private record Target(BlockPosition position, Place place, Map<String, String> serverInfo) {}

    /**
     * Connect switches with doors, windows or gates. A connection with the same name is replaced.
     *
     * @param name     package of the states and rules
     * @param switches blocks that become switches
     * @param doors    blocks that are openable already
     * @throws IllegalArgumentException if a block is missing or one of the doors is not openable, nothing is changed
     *                                  then
     */
    public Connection connect(
            String worldId,
            String name,
            List<BlockPosition> switches,
            List<BlockPosition> doors,
            Options options,
            Integer epoch) {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Name " + name + " must be letters, digits and _ only");
        }
        if (switches.isEmpty() || doors.isEmpty()) {
            throw new IllegalArgumentException("At least one switch and one door are needed");
        }
        WorldId world = WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId();
        requireOwnPackage(world, name);
        String condition = conditionOf(name, switches.size(), options.any());
        BlockModifier on = options.onType() == null ? null : lookOf(world, options.onType());

        List<Change> changes = new ArrayList<>();
        boolean visible = true;
        for (int i = 0; i < switches.size(); i++) {
            Place place = blockService.require(worldId, ModelEditService.toVector(switches.get(i)), epoch);
            Block block = toSwitch(place.block().getBlock(), name, i, on);
            visible &= hasLook(world, block);
            changes.add(new Change(place, block));
        }
        List<Target> targets = doors.stream()
                .map(door -> requireOpenable(worldId, door, epoch))
                .toList();
        targets.forEach(target -> changes.add(new Change(
                target.place(),
                BlockServerInfoService.withServerInfo(
                        target.place().block().getBlock(),
                        withCondition(target.serverInfo(), options.byHand() ? null : condition),
                        true))));

        List<String> layers = blockService.draft(changes).stream()
                .map(place -> place.layer().getName())
                .distinct()
                .toList();
        logicService.deletePackage(world.getId(), name);
        for (int i = 0; i < switches.size(); i++) {
            logicService.defineState(
                    world.getId(), name + "." + stateOf(i), OFF, "Switch at " + keyOf(switches.get(i)));
        }
        List<LogicEffect> open = statusEffects(targets, "open");
        if (options.resetAfter() != null) {
            open.addAll(resetEffects(switches, options.resetAfter()));
        }
        List<Rule> rules = List.of(
                saveRule(world, name, OPEN_RULE, condition, open, epoch),
                saveRule(world, name, CLOSE_RULE, "!(" + condition + ")", statusEffects(targets, "closed"), epoch));
        return new Connection(name, visible, layers, rules);
    }

    /** The package is replaced, it must not contain rules of somebody else. */
    private void requireOwnPackage(WorldId world, String name) {
        logicService.listRules(world.getId(), name, null).stream()
                .map(Rule::name)
                .filter(rule -> !rule.equals(name + OPEN_RULE) && !rule.equals(name + CLOSE_RULE))
                .findFirst()
                .ifPresent(rule -> {
                    throw new IllegalArgumentException(
                            "Package " + name + " contains the rule " + rule + " already, use another name");
                });
    }

    private Rule saveRule(
            WorldId world, String name, String suffix, String condition, List<LogicEffect> effects, Integer epoch) {
        return logicService.saveRule(
                world.getId(), new Rule(name + suffix, name, null, condition, effects, true, null, null), epoch);
    }

    private static String conditionOf(String name, int switches, boolean any) {
        return IntStream.range(0, switches)
                .mapToObj(i -> "state." + name + "." + stateOf(i) + " == '" + ON + "'")
                .collect(Collectors.joining(any ? " || " : " && "));
    }

    private static Block toSwitch(Block source, String name, int index, BlockModifier on) {
        Block block = BlockServerInfoService.withServerInfo(
                source,
                Map.of(
                        "action",
                        "toggle",
                        "states",
                        OFF + "," + ON,
                        "logic",
                        "state." + name + "." + stateOf(index) + " = '{status}'"),
                true);
        if (on != null) {
            Map<String, BlockModifier> modifiers =
                    block.getModifiers() == null ? new HashMap<>() : new HashMap<>(block.getModifiers());
            modifiers.put(ON, on);
            block.setModifiers(modifiers);
        }
        return block;
    }

    /** Appearance of a block type, without its physics. */
    private BlockModifier lookOf(WorldId world, String blockType) {
        BlockModifier look = typeOf(world, blockType).getModifiers().get(BlockUtil.DEFAULT_STATUS);
        BlockModifier on = new BlockModifier();
        on.setVisibility(ModifierCopy.of(look.getVisibility()));
        on.setIllumination(look.getIllumination());
        return on;
    }

    private boolean hasLook(WorldId world, Block block) {
        return block.getModifiers() != null && block.getModifiers().containsKey(ON)
                || typeOf(world, block.getBlockTypeId()).getModifiers().containsKey(ON);
    }

    private BlockType typeOf(WorldId world, String blockType) {
        return blockTypeService
                .findByBlockId(world, blockType)
                .map(WBlockType::getPublicData)
                .filter(type -> type.getModifiers() != null)
                .orElseThrow(() -> new IllegalArgumentException("Unknown block type: " + blockType));
    }

    private Target requireOpenable(String worldId, BlockPosition position, Integer epoch) {
        Place place = blockService.require(worldId, ModelEditService.toVector(position), epoch);
        BlockMetadata metadata = place.block().getBlock().getMetadata();
        Map<String, String> serverInfo =
                metadata == null || metadata.getServer() == null ? Map.of() : metadata.getServer();
        String action = serverInfo.get("action");
        if (!"door".equals(action) && !"window".equals(action)) {
            throw new IllegalArgumentException(
                    "Block at " + keyOf(position) + " cannot be opened, make it a door with openable_set first");
        }
        return new Target(position, place, serverInfo);
    }

    private static Map<String, String> withCondition(Map<String, String> serverInfo, String condition) {
        Map<String, String> changed = new TreeMap<>(serverInfo);
        if (condition == null) {
            changed.remove("condition");
        } else {
            changed.put("condition", condition);
        }
        return changed;
    }

    private static List<LogicEffect> statusEffects(List<Target> targets, String status) {
        return targets.stream()
                .map(target -> {
                    Map<String, String> info = target.serverInfo();
                    Map<String, String> parameters = new TreeMap<>();
                    parameters.put("blockKey", keyOf(target.position()));
                    parameters.put("value", status);
                    parameters.put("action", info.get("action"));
                    // The defaults of the actions
                    parameters.put(
                            "toggleType",
                            StringUtils.defaultIfBlank(
                                    info.get("toggleType"), "window".equals(info.get("action")) ? "single" : "auto"));
                    if (info.get("toggleGroup") != null) {
                        parameters.put("toggleGroup", info.get("toggleGroup"));
                    }
                    if (info.get("defaultDoorState") != null) {
                        parameters.put("defaultState", info.get("defaultDoorState"));
                    }
                    return new LogicEffect(LogicEditService.BLOCK_STATUS, parameters);
                })
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** The rule that closes the doors follows, because the states change. */
    private static List<LogicEffect> resetEffects(List<BlockPosition> switches, int seconds) {
        List<LogicEffect> effects = new ArrayList<>();
        Map<String, String> states = new TreeMap<>();
        states.put(LogicEffect.DELAY, String.valueOf(seconds));
        for (int i = 0; i < switches.size(); i++) {
            effects.add(new LogicEffect(
                    LogicEditService.BLOCK_STATUS,
                    Map.of(
                            "blockKey",
                            keyOf(switches.get(i)),
                            "value",
                            OFF,
                            "defaultState",
                            OFF,
                            LogicEffect.DELAY,
                            String.valueOf(seconds))));
            states.put(stateOf(i), OFF);
        }
        effects.add(new LogicEffect(LogicEditService.STATE_UPDATE, states));
        return effects;
    }

    private static String stateOf(int index) {
        return "switch" + (index + 1);
    }

    private static String keyOf(BlockPosition position) {
        return position.x() + "," + position.y() + "," + position.z();
    }
}
