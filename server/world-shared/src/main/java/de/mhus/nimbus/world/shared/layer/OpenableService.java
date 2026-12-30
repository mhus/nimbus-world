package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.PhysicsModifier;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Makes existing blocks doors, windows or gates that players can open and close. A block needs a look for the status
 * open, is solid while it is closed and gets the action for the gameplay. All changes are drafts.
 */
@Service
@RequiredArgsConstructor
public class OpenableService {

    private static final int QUARTER = 90;
    private static final int FULL_CIRCLE = 360;
    private static final int OFFSETS = 24;

    /** The corner on the other side in x of each of the 8 corners. */
    private static final int[] MIRRORED_CORNERS = {1, 0, 3, 2, 5, 4, 7, 6};

    private final VisibleBlockService blockService;
    private final WBlockTypeService blockTypeService;
    private final WWorldService worldService;

    /** How a block looks while it is open. */
    public enum Opening {
        /** As its block type defines it. */
        TYPE,
        /** As its block type defines it, with the hinge at the other side. */
        MIRRORED,
        /** Turned by 90 degrees around its center. */
        TURNED,
        /** Turned by 90 degrees around its center into the other direction. */
        TURNED_BACK,
        /** Not visible. */
        HIDDEN
    }

    /** What happens when a player uses it, only the sounds and the handling of neighbors differ. */
    public enum Kind {
        DOOR,
        WINDOW
    }

    /**
     * @param opening    null for the look of the block type
     * @param kind       null to take it from the block type
     * @param together   true if all of them open at once
     * @param serverInfo more parameters of the action
     */
    public record Options(Opening opening, Kind kind, boolean together, Map<String, String> serverInfo) {}

    /**
     * @param model model of the block, null if it belongs to none
     * @param epoch epoch of the draft
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Openable(
            BlockPosition position,
            String block,
            String layer,
            String model,
            int epoch,
            Map<String, String> serverInfo) {}

    /**
     * Draft to make the blocks at these positions usable. The other half of a door is included.
     *
     * @throws IllegalArgumentException if one of them is missing or has no look for the status open, nothing is
     *                                  changed then
     */
    public List<Openable> set(String worldId, List<BlockPosition> positions, Options options, Integer epoch) {
        if (positions.isEmpty()) {
            throw new IllegalArgumentException("At least one position is needed");
        }
        WorldId world = WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId();
        Map<Vector3Int, Place> places = new LinkedHashMap<>();
        for (BlockPosition position : positions) {
            Vector3Int vector = ModelEditService.toVector(position);
            Place place = blockService.require(worldId, vector, epoch);
            places.put(vector, place);
            addOtherHalf(world, place, 1, epoch, places);
            addOtherHalf(world, place, -1, epoch, places);
        }
        String group =
                options.together() ? groupOf(world, places.keySet().stream().toList()) : null;
        List<Change> changes = new ArrayList<>();
        places.values().forEach(place -> changes.add(new Change(place, toOpenable(world, place, options, group))));
        return blockService.draft(changes).stream()
                .map(OpenableService::toOpenable)
                .toList();
    }

    private void addOtherHalf(WorldId world, Place place, int dy, Integer epoch, Map<Vector3Int, Place> places) {
        Block block = place.block().getBlock();
        if (typeOf(world, block).getType() != BlockTypeType.DOOR) {
            return;
        }
        Vector3Int position = block.getPosition();
        Vector3Int neighbor = Vector3Int.builder()
                .x(position.getX())
                .y(position.getY() + dy)
                .z(position.getZ())
                .build();
        blockService
                .find(world.getId(), neighbor, epoch)
                .filter(half -> typeOf(world, half.block().getBlock()).getType() == BlockTypeType.DOOR)
                .ifPresent(half -> places.putIfAbsent(neighbor, half));
    }

    /** The gameplay looks for the blocks of a group in one chunk only. */
    private String groupOf(WorldId worldId, List<Vector3Int> positions) {
        WWorld world = worldService
                .getByWorldId(worldId.getId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        if (positions.stream()
                        .map(position -> world.getChunkKey(position.getX(), position.getZ()))
                        .distinct()
                        .count()
                > 1) {
            throw new IllegalArgumentException(
                    "Blocks that open together have to be in the same chunk, there is a chunk boundary between them");
        }
        return TypeUtil.toStringWorldCoord(positions.getFirst());
    }

    private Block toOpenable(WorldId world, Place place, Options options, String group) {
        Block source = place.block().getBlock();
        BlockType type = typeOf(world, source);
        Block block = BlockServerInfoService.withServerInfo(source, serverInfoOf(source, type, options, group), true);
        BlockUtil.normalizeStatus(block);
        Map<String, BlockModifier> modifiers =
                block.getModifiers() == null ? new HashMap<>() : new HashMap<>(block.getModifiers());
        BlockModifier closed = ModifierCopy.of(modifiers.get(BlockUtil.DEFAULT_STATUS));
        BlockModifier open = openModifier(block, type, closed, modifiers.get(BlockUtil.OPEN_STATUS), options.opening());
        PhysicsModifier barrier = solid(closed.getPhysics(), true);
        // Otherwise players step over a gate that is one block high
        barrier.setAutoClimbable(false);
        closed.setPhysics(barrier);
        open.setPhysics(solid(open.getPhysics(), false));
        modifiers.put(BlockUtil.DEFAULT_STATUS, closed);
        modifiers.put(BlockUtil.OPEN_STATUS, open);
        block.setModifiers(modifiers);
        return block;
    }

    private static BlockModifier openModifier(
            Block block, BlockType type, BlockModifier closed, BlockModifier current, Opening opening) {
        BlockModifier typeOpen = modifierOf(type, BlockUtil.OPEN_STATUS);
        if (opening == null || opening == Opening.TYPE) {
            if (typeOpen != null) {
                return new BlockModifier();
            }
            if (opening == null && current != null) {
                return ModifierCopy.of(current);
            }
            throw noOpenLook(block);
        }
        if (opening == Opening.MIRRORED) {
            if (typeOpen == null
                    || typeOpen.getVisibility() == null
                    || typeOpen.getVisibility().getOffsets() == null
                    || typeOpen.getVisibility().getOffsets().size() < OFFSETS) {
                throw noOpenLook(block);
            }
            BlockModifier open = new BlockModifier();
            open.setVisibility(VisibilityModifier.builder()
                    .offsets(mirror(typeOpen.getVisibility().getOffsets()))
                    .build());
            return open;
        }
        // The status open does not take over what the block defines for the default status
        BlockModifier open = ModifierCopy.of(closed);
        VisibilityModifier visibility = ModifierCopy.of(closed.getVisibility());
        if (opening == Opening.HIDDEN) {
            visibility.setShape(Shape.INVISIBLE.getTsIndex());
        } else {
            visibility.setRotation(turn(directionOf(block, type, closed), opening == Opening.TURNED ? 1 : -1));
        }
        open.setVisibility(visibility);
        return open;
    }

    private static RotationXY directionOf(Block block, BlockType type, BlockModifier closed) {
        if (block.getRotation() != null) {
            return block.getRotation();
        }
        if (closed.getVisibility() != null && closed.getVisibility().getRotation() != null) {
            return closed.getVisibility().getRotation();
        }
        BlockModifier typeClosed = modifierOf(type, BlockUtil.DEFAULT_STATUS);
        return typeClosed == null
                        || typeClosed.getVisibility() == null
                        || typeClosed.getVisibility().getRotation() == null
                ? RotationXY.builder().x(0).y(0).build()
                : typeClosed.getVisibility().getRotation();
    }

    private static RotationXY turn(RotationXY direction, int quarters) {
        return RotationXY.builder()
                .x(direction.getX())
                .y((direction.getY() + quarters * QUARTER + FULL_CIRCLE) % FULL_CIRCLE)
                .build();
    }

    private static List<Float> mirror(List<Float> offsets) {
        List<Float> mirrored = new ArrayList<>();
        for (int corner : MIRRORED_CORNERS) {
            mirrored.add(0 - offsets.get(corner * 3));
            mirrored.add(offsets.get(corner * 3 + 1));
            mirrored.add(offsets.get(corner * 3 + 2));
        }
        return mirrored;
    }

    private static PhysicsModifier solid(PhysicsModifier source, boolean solid) {
        PhysicsModifier physics = ModifierCopy.of(source);
        physics.setSolid(solid);
        return physics;
    }

    private static Map<String, String> serverInfoOf(Block block, BlockType type, Options options, String group) {
        Kind kind = options.kind() != null
                ? options.kind()
                : type.getType() == BlockTypeType.WINDOW ? Kind.WINDOW : Kind.DOOR;
        Map<String, String> info = new TreeMap<>();
        info.put("action", kind == Kind.WINDOW ? "window" : "door");
        info.put("value", "toggle");
        if (group != null) {
            info.put("toggleType", "group");
            info.put("toggleGroup", group);
        }
        if (options.serverInfo() != null) {
            info.putAll(options.serverInfo());
        }
        return info;
    }

    private static BlockModifier modifierOf(BlockType type, String status) {
        return type.getModifiers() == null ? null : type.getModifiers().get(status);
    }

    private BlockType typeOf(WorldId world, Block block) {
        return blockTypeService
                .findByBlockId(world, block.getBlockTypeId())
                .map(WBlockType::getPublicData)
                .orElseThrow(() -> new IllegalArgumentException("Unknown block type: " + block.getBlockTypeId()));
    }

    private static IllegalArgumentException noOpenLook(Block block) {
        return new IllegalArgumentException(
                "Block type " + block.getBlockTypeId() + " at "
                        + TypeUtil.toStringWorldCoord(block.getPosition())
                        + " defines no look for the status open. Give it an openBox or use the opening TURNED, TURNED_BACK or HIDDEN");
    }

    private static Openable toOpenable(Place place) {
        Block block = place.block().getBlock();
        Vector3Int position = block.getPosition();
        return new Openable(
                new BlockPosition(position.getX(), position.getY(), position.getZ()),
                block.getBlockTypeId(),
                place.layer().getName(),
                place.model(),
                place.epoch(),
                block.getMetadata().getServer());
    }
}
