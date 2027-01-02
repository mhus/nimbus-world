package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Placement of a {@link WLayerModel} in the world: rotate around the origin of
 * the model, then move to the mount point. The only place that converts between
 * model and world coordinates, so that reading and writing always match.
 *
 * @param rotation number of 90 degree steps, each maps (x, z) to (-z, x)
 */
public record ModelTransform(int mountX, int mountY, int mountZ, int rotation) {

    private static final int STEPS = 4;
    private static final int DEGREES_PER_STEP = 90;
    private static final int FULL_CIRCLE = 360;
    private static final int AXES = 3;
    private static final int CORNER_VALUES = 8 * AXES;

    /** Color and transparency of water follow the corners */
    private static final int MAX_CORNER_VALUES = CORNER_VALUES + 4;

    /** The center of a round body, e.g. a treetop, follows the corners. It is relative to the block. */
    private static final int ROUND_CENTER_VALUES = CORNER_VALUES + AXES;

    private static final float BLOCK_CENTER = 0.5f;

    public ModelTransform {
        rotation = Math.floorMod(rotation, STEPS);
    }

    public static ModelTransform of(WLayerModel model) {
        return new ModelTransform(model.getMountX(), model.getMountY(), model.getMountZ(), model.getRotation());
    }

    public Vector3Int toWorld(Vector3Int local) {
        Vector3Int rotated = rotate(local.getX(), local.getY(), local.getZ(), rotation);
        return vector(rotated.getX() + mountX, rotated.getY() + mountY, rotated.getZ() + mountZ);
    }

    public Vector3Int toLocal(Vector3Int world) {
        return rotate(world.getX() - mountX, world.getY() - mountY, world.getZ() - mountZ, STEPS - rotation);
    }

    /** Copy of the block at its world position, facing its world direction. */
    public Block toWorld(Block local) {
        return copy(local, toWorld(local.getPosition()), rotation);
    }

    /** Copy of the block at its model position, facing its model direction. */
    public Block toLocal(Block world) {
        return copy(world, toLocal(world.getPosition()), STEPS - rotation);
    }

    private static Vector3Int rotate(int x, int y, int z, int steps) {
        return switch (Math.floorMod(steps, STEPS)) {
            case 1 -> vector(-z, y, x);
            case 2 -> vector(-x, y, -z);
            case 3 -> vector(z, y, -x);
            default -> vector(x, y, z);
        };
    }

    /**
     * The client turns a block by a positive yaw from (x, z) to (z, -x), which is
     * opposite to the rotation of a model. Blocks without a rotation have no
     * direction and stay as they are.
     */
    private static RotationXY rotate(RotationXY direction, int steps) {
        if (direction == null) {
            return null;
        }
        double yaw = (direction.getY() - Math.floorMod(steps, STEPS) * DEGREES_PER_STEP) % FULL_CIRCLE;
        return RotationXY.builder()
                .x(direction.getX())
                .y(yaw < 0 ? yaw + FULL_CIRCLE : yaw)
                .build();
    }

    /**
     * Corners of a block that were moved, e.g. of a sloped bridge. The client turns them together with the block, only
     * those of a block without a rotation have to be turned here. Shorter and longer lists have another meaning that
     * depends on the shape.
     */
    private static List<Float> rotate(List<Float> offsets, int steps) {
        int turns = Math.floorMod(steps, STEPS);
        if (turns == 0 || offsets == null || offsets.size() < CORNER_VALUES || offsets.size() > MAX_CORNER_VALUES) {
            return offsets;
        }
        List<Float> rotated = new ArrayList<>(offsets);
        for (int corner = 0; corner < CORNER_VALUES / AXES; corner++) {
            // Both the lower and the upper corners are listed in the direction of the rotation
            int layer = corner / STEPS * STEPS;
            int target = layer + (corner + turns) % STEPS;
            turn(offsets, corner * AXES, rotated, target * AXES, turns, 0);
        }
        if (offsets.size() == ROUND_CENTER_VALUES) {
            turn(offsets, CORNER_VALUES, rotated, CORNER_VALUES, turns, BLOCK_CENTER);
        }
        return rotated;
    }

    /** Turn the vector at an index around a center in x and z. */
    private static void turn(List<Float> source, int from, List<Float> target, int to, int turns, float center) {
        float x = source.get(from) - center;
        float z = source.get(from + 2) - center;
        for (int turn = 0; turn < turns; turn++) {
            float before = x;
            x = 0 - z; // Not -0
            z = before;
        }
        target.set(to, x + center);
        target.set(to + 1, source.get(from + 1));
        target.set(to + 2, z + center);
    }

    /** Modifiers for a status may turn the block into another direction, e.g. an open door. */
    private static Map<String, BlockModifier> rotate(Map<String, BlockModifier> modifiers, int steps) {
        if (modifiers == null || Math.floorMod(steps, STEPS) == 0) {
            return modifiers;
        }
        Map<String, BlockModifier> rotated = new HashMap<>();
        modifiers.forEach((status, modifier) -> rotated.put(status, rotate(modifier, steps)));
        return rotated;
    }

    private static BlockModifier rotate(BlockModifier modifier, int steps) {
        if (modifier.getVisibility() == null || modifier.getVisibility().getRotation() == null) {
            return modifier;
        }
        VisibilityModifier visibility = ModifierCopy.of(modifier.getVisibility());
        visibility.setRotation(rotate(visibility.getRotation(), steps));
        BlockModifier rotated = ModifierCopy.of(modifier);
        rotated.setVisibility(visibility);
        return rotated;
    }

    private static Block copy(Block source, Vector3Int position, int steps) {
        return Block.builder()
                .position(position)
                .blockTypeId(source.getBlockTypeId())
                .offsets(source.getRotation() == null ? rotate(source.getOffsets(), steps) : source.getOffsets())
                .rotation(rotate(source.getRotation(), steps))
                .faceVisibility(source.getFaceVisibility())
                .status(source.getStatus())
                .modifiers(rotate(source.getModifiers(), steps))
                .metadata(source.getMetadata())
                .level(source.getLevel())
                .source(source.getSource())
                .build();
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
