package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;

/**
 * Moves the upper corners of water blocks: a step of one block becomes a slope, the edge of a waterfall is rounded, and
 * water stands a bit below its banks. All columns around a corner move it to the same height, so there are no gaps.
 */
@RequiredArgsConstructor
public class WaterSlope {

    /** How far the water is below the upper side of its blocks. */
    private static final float LOWERED = 0.12f;

    /** How far the ground under water stays below the surface, so that it does not flicker. */
    private static final float COVERED = 0.05f;

    private static final int OFFSET_COUNT = 24;
    private static final int UPPER_CORNERS = 4;
    /** Order of the corners in the offsets of a block. */
    private static final int[][] CORNERS = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};

    private final WFlat flat;
    private final FlatWater water;

    /**
     * Offsets of the block at the surface of the water.
     *
     * @return x, y and z of all corners, empty if the block is not the surface
     */
    public Optional<List<Float>> findOffsets(int x, int y, int z) {
        if (water.surfaceAt(x, z) != y || y <= flat.getSeaLevel()) {
            return Optional.empty();
        }
        List<Float> offsets = new ArrayList<>(Collections.nCopies(OFFSET_COUNT, 0f));
        for (int corner = 0; corner < CORNERS.length; corner++) {
            offsets.set(
                    (UPPER_CORNERS + corner) * 3 + 1, findOffset(x + CORNERS[corner][0], z + CORNERS[corner][1], y));
        }
        return Optional.of(offsets);
    }

    /**
     * The corners of the ground are raised to higher neighbors. Under water that would let the bed stick out beside the
     * banks, so they stay below the surface.
     *
     * @param offsets of the ground block, will be changed
     */
    public void keepBedCovered(List<Float> offsets, int x, int z, int level) {
        int surface = water.surfaceAt(x, z);
        if (surface <= level || surface <= flat.getSeaLevel()) {
            return;
        }
        for (int corner = 0; corner < CORNERS.length; corner++) {
            int index = (UPPER_CORNERS + corner) * 3 + 1;
            float highest =
                    surface - level + findOffset(x + CORNERS[corner][0], z + CORNERS[corner][1], surface) - COVERED;
            offsets.set(index, Math.min(offsets.get(index), highest));
        }
    }

    /** @param cornerX the corner with the lowest x and z of the column with the same coordinates */
    private float findOffset(int cornerX, int cornerZ, int surface) {
        int count = 0;
        float sum = 0;
        for (int x = cornerX - 1; x <= cornerX; x++) {
            for (int z = cornerZ - 1; z <= cornerZ; z++) {
                int other = water.surfaceAt(x, z);
                if (other == FlatWater.NONE) {
                    continue;
                }
                if (other == flat.getSeaLevel() && surface - other == 1) {
                    // The sea is always flat, so the river has to go all the way down
                    return -1;
                }
                count++;
                // Below a waterfall the water is not raised
                sum += other > surface + 1 ? 0 : Math.max(-1, other - surface);
            }
        }
        return (count == 0 ? 0 : sum / count) - LOWERED;
    }
}
