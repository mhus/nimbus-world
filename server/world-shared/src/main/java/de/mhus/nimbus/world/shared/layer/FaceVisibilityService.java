package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Calculates which faces of the blocks in a chunk are visible.
 * Used when a chunk is rendered from its layers and when drafts are laid over a rendered chunk.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FaceVisibilityService {

    private static final int TOP = 1;
    private static final int BOTTOM = 2;
    private static final int LEFT = 4;
    private static final int RIGHT = 8;
    private static final int FRONT = 16;
    private static final int BACK = 32;
    private static final int FIXED = 64;

    /** Position of the upper corners in the offsets of a block. */
    private static final int UPPER_CORNERS = 4;

    private static final float MEETING_TOLERANCE = 0.01f;

    private static final Set<BlockTypeType> COVERING_TYPES =
            Set.of(BlockTypeType.GROUND, BlockTypeType.PATH, BlockTypeType.BLOCK);

    private final WBlockTypeService blockTypeService;

    /** @param lower if the block type is lower than a whole block, e.g. a path: its neighbors show a bit of their side */
    private record Shape(BlockTypeType type, boolean lower) {}

    private record Position(int x, int y, int z) {
        static Position of(Block block) {
            return new Position(
                    block.getPosition().getX(),
                    block.getPosition().getY(),
                    block.getPosition().getZ());
        }
    }

    /**
     * Set the face visibility of all GROUND, PATH and BLOCK type blocks of a chunk.
     * A face is hidden only if another block of these types covers it completely. Faces at the chunk boundary stay
     * visible. Water shows its sides only beside air, e.g. at a step or a waterfall. Its neighbors in the next
     * chunk are not known, there the sides stay hidden: walls in the middle of a lake would be worse than a gap.
     * They also stay hidden if the surface slopes down to the water below.
     * Blocks of other types and blocks with the FIXED bit are not changed.
     *
     * @param blocks    all blocks of the chunk
     * @param cx        chunk X coordinate
     * @param cz        chunk Z coordinate
     * @param chunkSize chunk size
     * @param worldId   world to look up the block types
     */
    public void apply(Collection<Block> blocks, int cx, int cz, int chunkSize, String worldId) {
        WorldId wid = WorldId.of(worldId).orElse(null);
        if (wid == null) {
            log.warn("Invalid worldId for face visibility calculation: {}", worldId);
            return;
        }

        int minX = cx * chunkSize;
        int maxX = minX + chunkSize - 1;
        int minZ = cz * chunkSize;
        int maxZ = minZ + chunkSize - 1;

        Map<String, Optional<Shape>> shapes = new HashMap<>();
        Map<Position, Block> covering = new HashMap<>();
        Set<Position> lower = new HashSet<>();
        Map<Position, Block> water = new HashMap<>();
        for (Block block : blocks) {
            if (block == null || block.getPosition() == null || block.getBlockTypeId() == null) {
                continue;
            }
            Shape shape = shapes.computeIfAbsent(block.getBlockTypeId(), id -> findShape(wid, id))
                    .orElse(null);
            if (shape == null) {
                // Unknown block type or one without a type, as in old worlds
                continue;
            }
            BlockTypeType type = shape.type();
            if (COVERING_TYPES.contains(type)) {
                covering.put(Position.of(block), block);
                if (shape.lower()) {
                    lower.add(Position.of(block));
                }
            } else if (type == BlockTypeType.WATER) {
                water.put(Position.of(block), block);
            }
        }

        Set<Position> positions = covering.keySet();
        for (Block block : covering.values()) {
            if (isFixed(block)) {
                continue;
            }
            int x = block.getPosition().getX();
            int y = block.getPosition().getY();
            int z = block.getPosition().getZ();

            boolean isLower = lower.contains(new Position(x, y, z));
            Predicate<Position> open = other -> !positions.contains(other) || !isLower && lower.contains(other);
            int visible = 0;
            if (isLower || !positions.contains(new Position(x, y + 1, z))) visible |= TOP;
            if (open.test(new Position(x, y - 1, z))) visible |= BOTTOM;
            if (x == minX || open.test(new Position(x - 1, y, z))) visible |= LEFT;
            if (x == maxX || open.test(new Position(x + 1, y, z))) visible |= RIGHT;
            if (z == maxZ || open.test(new Position(x, y, z + 1))) visible |= FRONT;
            if (z == minZ || open.test(new Position(x, y, z - 1))) visible |= BACK;
            block.setFaceVisibility(visible);
        }
        water.forEach((position, block) -> {
            if (!isFixed(block)) {
                block.setFaceVisibility(findOpenFaces(position, covering.keySet(), water, minX, maxX, minZ, maxZ));
            }
        });
        log.debug("Applied face visibility to chunk {}:{}, blocks: {}", cx, cz, covering.size());
    }

    private static int findOpenFaces(
            Position position,
            Set<Position> covering,
            Map<Position, Block> water,
            int minX,
            int maxX,
            int minZ,
            int maxZ) {
        Predicate<Position> open = other -> !covering.contains(other) && !water.containsKey(other);
        int x = position.x();
        int y = position.y();
        int z = position.z();
        Block block = water.get(position);
        int visible = 0;
        if (open.test(new Position(x, y + 1, z))) visible |= TOP;
        if (open.test(new Position(x, y - 1, z))) visible |= BOTTOM;
        if (x > minX
                && open.test(new Position(x - 1, y, z))
                && !meets(block, 0, 3, water.get(new Position(x - 1, y - 1, z)), 1, 2)) visible |= LEFT;
        if (x < maxX
                && open.test(new Position(x + 1, y, z))
                && !meets(block, 1, 2, water.get(new Position(x + 1, y - 1, z)), 0, 3)) visible |= RIGHT;
        if (z < maxZ
                && open.test(new Position(x, y, z + 1))
                && !meets(block, 3, 2, water.get(new Position(x, y - 1, z + 1)), 0, 1)) visible |= FRONT;
        if (z > minZ
                && open.test(new Position(x, y, z - 1))
                && !meets(block, 0, 1, water.get(new Position(x, y - 1, z - 1)), 3, 2)) visible |= BACK;
        return visible;
    }

    /** If the surface of the upper water ends at the height of the surface of the lower water beside it. */
    private static boolean meets(Block upper, int upperA, int upperB, Block lower, int lowerA, int lowerB) {
        return lower != null
                && raised(upper, upperA) + 1 <= raised(lower, lowerA) + MEETING_TOLERANCE
                && raised(upper, upperB) + 1 <= raised(lower, lowerB) + MEETING_TOLERANCE;
    }

    /** @param corner of the upper side, order (x0,z0), (x1,z0), (x1,z1), (x0,z1) */
    private static float raised(Block block, int corner) {
        List<Float> offsets = block.getOffsets();
        int index = (UPPER_CORNERS + corner) * 3 + 1;
        return offsets == null || offsets.size() <= index || offsets.get(index) == null ? 0 : offsets.get(index);
    }

    private static boolean isFixed(Block block) {
        return block.getFaceVisibility() != null && (block.getFaceVisibility() & FIXED) != 0;
    }

    private Optional<Shape> findShape(WorldId worldId, String blockTypeId) {
        return blockTypeService
                .findByBlockId(worldId, blockTypeId)
                .map(WBlockType::getPublicData)
                .filter(data -> data.getType() != null)
                .map(data -> new Shape(data.getType(), isLower(data)));
    }

    private static boolean isLower(BlockType blockType) {
        List<Float> offsets = Optional.ofNullable(blockType.getModifiers())
                .map(modifiers ->
                        modifiers.get(blockType.getInitialStatus() == null ? "default" : blockType.getInitialStatus()))
                .map(BlockModifier::getVisibility)
                .map(VisibilityModifier::getOffsets)
                .orElse(List.of());
        for (int corner = UPPER_CORNERS; corner < 2 * UPPER_CORNERS; corner++) {
            int index = corner * 3 + 1;
            if (index < offsets.size() && offsets.get(index) != null && offsets.get(index) < 0) {
                return true;
            }
        }
        return false;
    }
}
