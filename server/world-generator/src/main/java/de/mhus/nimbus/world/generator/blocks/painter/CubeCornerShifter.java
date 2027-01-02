package de.mhus.nimbus.world.generator.blocks.painter;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.ToDoubleFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Moves the corners of cubes. The shift depends on the place of the corner only, so cubes
 * that share a corner stay closed, also if they are painted one after the other.
 */
@Component
@RequiredArgsConstructor
public class CubeCornerShifter {

    /** Corners in the order of the offsets: around the bottom, then around the top. */
    private static final int[][] CORNERS = {
        {0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}, {0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {0, 1, 1}
    };

    private final WBlockTypeService blockTypeService;

    /** For one painter. Block types are looked up once, a later drawing sees what was changed since. */
    public Drawing newDrawing() {
        return new Drawing();
    }

    /** Remembers which block types are cubes. */
    public final class Drawing {

        private final Map<String, Boolean> cubes = new HashMap<>();

        private Drawing() {}

        /**
         * Shift the corners of a block, other shapes than cubes stay as they are.
         *
         * @param block with position and block type
         * @param shift of one axis of a corner, in blocks
         */
        public void shift(String worldId, Block block, ToDoubleFunction<Random> shift) {
            if (cubes.computeIfAbsent(block.getBlockTypeId(), type -> isCube(worldId, type))) {
                moveCorners(block, shift);
            }
        }
    }

    private static void moveCorners(Block block, ToDoubleFunction<Random> shift) {
        List<Float> offsets = new ArrayList<>(CORNERS.length * 3);
        for (int[] corner : CORNERS) {
            Random random = randomOf(
                    block.getPosition().getX() + corner[0],
                    block.getPosition().getY() + corner[1],
                    block.getPosition().getZ() + corner[2]);
            for (int axis = 0; axis < 3; axis++) {
                offsets.add((float) shift.applyAsDouble(random));
            }
        }
        block.setOffsets(offsets);
    }

    private static Random randomOf(int x, int y, int z) {
        long seed = x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        seed = (seed ^ seed >>> 30) * 0xBF58476D1CE4E5B9L;
        seed = (seed ^ seed >>> 27) * 0x94D049BB133111EBL;
        return new Random(seed ^ seed >>> 31);
    }

    private boolean isCube(String worldId, String blockTypeId) {
        return WorldId.of(worldId)
                .flatMap(id -> blockTypeService.findByBlockId(id, blockTypeId))
                .map(CubeCornerShifter::isCube)
                .orElse(false);
    }

    private static boolean isCube(WBlockType blockType) {
        return Optional.ofNullable(blockType.getPublicData())
                .map(BlockType::getModifiers)
                .map(modifiers -> modifiers.get(BlockUtil.DEFAULT_STATUS))
                .map(BlockModifier::getVisibility)
                .map(visibility -> visibility.getShape())
                .filter(shape -> shape == Shape.CUBE.getTsIndex())
                .isPresent();
    }
}
