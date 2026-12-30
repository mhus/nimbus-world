package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.generator.WFlatState;
import java.util.HashMap;
import java.util.Map;

/**
 * Limits an operation to an area. Some operations reach over their area, e.g. a lake with a larger radius.
 *
 * @param fade blocks over which the result runs out towards the border of the area, 0 for a sharp border
 */
record AreaMask(FlatPreview.Section section, int fade) {

    /** Mix the flat with its state before the operation. */
    void apply(WFlat flat, WFlatState before) {
        for (int x = 0; x < flat.getSizeX(); x++) {
            for (int z = 0; z < flat.getSizeZ(); z++) {
                double share = shareAt(x, z);
                int index = x + z * flat.getSizeX();
                int column = Byte.toUnsignedInt(before.columns()[index]);
                if (share == 1 || column == WFlat.MATERIAL_NOT_SET) {
                    continue;
                }
                int level = Byte.toUnsignedInt(before.levels()[index]);
                flat.setLevel(x, z, (int) Math.round(level + (flat.getLevel(x, z) - level) * share));
                // Columns in the area that had no surface before need one
                if (share == 0 || share < 0.5 && column != WFlat.MATERIAL_NOT_SET_MUTABLE) {
                    flat.setColumn(x, z, column);
                }
            }
        }
        mixExtraBlocks(flat, before);
    }

    private void mixExtraBlocks(WFlat flat, WFlatState before) {
        Map<String, String> extraBlocks = new HashMap<>();
        flat.getExtraBlocks().forEach((key, block) -> {
            int[] position = toPosition(key);
            if (shareAt(position[0], position[1]) >= 0.5) {
                extraBlocks.put(key, block);
            }
        });
        before.extraBlocks().forEach((key, block) -> {
            int[] position = toPosition(key);
            if (shareAt(position[0], position[1]) < 0.5) {
                extraBlocks.put(key, block);
            }
        });
        flat.getExtraBlocks().clear();
        flat.getExtraBlocks().putAll(extraBlocks);
    }

    /** x, z and y in the flat. */
    private static int[] toPosition(String key) {
        String[] parts = key.split("/");
        return new int[] {Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])};
    }

    /** 1 where the operation counts, 0 where the state before counts. */
    private double shareAt(int x, int z) {
        int fromWest = x - section.x();
        int fromEast = section.x() + section.sizeX() - 1 - x;
        int fromSouth = z - section.z();
        int fromNorth = section.z() + section.sizeZ() - 1 - z;
        int distanceX = Math.min(fromWest, fromEast);
        int distanceZ = Math.min(fromSouth, fromNorth);
        if (distanceX < 0 || distanceZ < 0) {
            return 0;
        }
        double radius = Math.min(fade, Math.min(section.sizeX(), section.sizeZ()) / 2.0);
        if (radius <= 0) {
            return 1;
        }
        // Distance to the rectangle without its border, so the corners become round
        double t = Math.min(
                1, Math.hypot(Math.max(0, radius - 0.5 - distanceX), Math.max(0, radius - 0.5 - distanceZ)) / radius);
        return 1 - t * t * (3 - 2 * t);
    }
}
