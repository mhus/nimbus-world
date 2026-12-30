package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import java.util.HashMap;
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
                .offsets(source.getOffsets())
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
