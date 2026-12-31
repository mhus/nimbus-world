package de.mhus.nimbus.world.generator.flat.hexgrid;

import de.mhus.nimbus.shared.utils.FastNoiseLite;
import java.util.Arrays;

/**
 * Irregular patches of another surface, e.g. dirt in the grass. Uses world coordinates, so that patches go on in the
 * next hex.
 */
class GroundPatches {

    private static final float PATCH_FREQUENCY = 0.03f;
    private static final float EDGE_FREQUENCY = 0.2f;
    private static final float EDGE_WEIGHT = 0.45f;
    private static final int SAMPLES = 64;
    private static final int SAMPLE_DISTANCE = 37;

    private final FastNoiseLite patches;
    private final FastNoiseLite edges;
    private final float threshold;

    /**
     * @param seed  the same seed and ratio give the same patches
     * @param ratio share of the ground that is covered, 0 to 1
     */
    GroundPatches(long seed, double ratio) {
        this.patches = noise((int) seed, PATCH_FREQUENCY);
        this.edges = noise((int) seed + 1, EDGE_FREQUENCY);
        this.threshold = findThreshold(ratio);
    }

    boolean contains(int worldX, int worldZ) {
        return value(worldX, worldZ) < threshold;
    }

    /** The values of noise are not evenly distributed, so the share is measured. */
    private float findThreshold(double ratio) {
        if (ratio <= 0) {
            return Float.NEGATIVE_INFINITY;
        }
        if (ratio >= 1) {
            return Float.POSITIVE_INFINITY;
        }
        float[] values = new float[SAMPLES * SAMPLES];
        for (int i = 0; i < values.length; i++) {
            values[i] = value(i % SAMPLES * SAMPLE_DISTANCE, i / SAMPLES * SAMPLE_DISTANCE);
        }
        Arrays.sort(values);
        return values[(int) (ratio * values.length)];
    }

    private float value(int worldX, int worldZ) {
        return patches.GetNoise((float) worldX, (float) worldZ)
                + EDGE_WEIGHT * edges.GetNoise((float) worldX, (float) worldZ);
    }

    private static FastNoiseLite noise(int seed, float frequency) {
        FastNoiseLite noise = new FastNoiseLite(seed);
        noise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        noise.SetFrequency(frequency);
        return noise;
    }
}
