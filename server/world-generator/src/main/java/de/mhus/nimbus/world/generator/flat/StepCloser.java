package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import lombok.RequiredArgsConstructor;

/** Leads the terrain of a flat to ground that can not be changed, so that there is no step between them. */
@RequiredArgsConstructor
public class StepCloser {

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Blocks per radian, so that bays and spurs are about 60 blocks apart. */
    private static final double WAVE_LENGTH = 10;

    private static final double MAX_VARIATION = 0.7;

    private final WFlat flat;
    private final FixedGround fixedGround;

    /** Ground in coordinates of the flat, may be outside of it. */
    @FunctionalInterface
    public interface FixedGround {

        /** @return null where is no fixed ground */
        Integer levelAt(int x, int z);
    }

    /** A column next to fixed ground and how much it is too low. */
    private record Step(int x, int z, double height) {}

    /** @param width distance over which the steps are spread */
    public void close(int width) {
        close(width, 0, 0);
    }

    /**
     * @param width      largest distance over which the steps are spread
     * @param randomness how much the distance varies, 0.0 to 1.0
     */
    public void close(int width, double randomness, long seed) {
        Random random = new Random(seed);
        double phaseX = random.nextDouble() * 2 * Math.PI;
        double phaseZ = random.nextDouble() * 2 * Math.PI;
        double[] heights = new double[flat.getSizeX() * flat.getSizeZ()];
        double[] weights = new double[heights.length];
        double[] nearest = new double[heights.length];
        Arrays.fill(nearest, width);
        for (Step step : findSteps()) {
            for (int x = Math.max(0, step.x() - width); x <= Math.min(flat.getSizeX() - 1, step.x() + width); x++) {
                for (int z = Math.max(0, step.z() - width); z <= Math.min(flat.getSizeZ() - 1, step.z() + width); z++) {
                    double distance = Math.hypot(x - step.x(), z - step.z());
                    if (distance >= width || flat.getColumn(x, z) == WFlat.MATERIAL_NOT_SET) {
                        continue;
                    }
                    int index = x + z * flat.getSizeX();
                    // The step of the column itself counts most, so it meets the ground next to it
                    double weight = 1 / (distance * distance + 0.01);
                    heights[index] += step.height() * weight;
                    weights[index] += weight;
                    nearest[index] = Math.min(nearest[index], distance);
                }
            }
        }
        for (int index = 0; index < heights.length; index++) {
            if (weights[index] > 0) {
                int x = index % flat.getSizeX();
                int z = index / flat.getSizeX();
                double wave = (Math.sin(x / WAVE_LENGTH + Math.sin(z / WAVE_LENGTH * 1.7 + phaseX))
                                + Math.sin(z / WAVE_LENGTH * 1.3 + Math.sin(x / WAVE_LENGTH * 0.6 + phaseZ)))
                        / 2;
                double reach = width * (1 - randomness * MAX_VARIATION * (wave + 1) / 2);
                double t = Math.min(1, nearest[index] / reach);
                double share = 1 - t * t * (3 - 2 * t);
                int level = (int) Math.round(flat.getLevel(x, z) + heights[index] / weights[index] * share);
                flat.setLevel(x, z, Math.clamp(level, 0, 255));
            }
        }
    }

    private List<Step> findSteps() {
        List<Step> steps = new ArrayList<>();
        for (int x = 0; x < flat.getSizeX(); x++) {
            for (int z = 0; z < flat.getSizeZ(); z++) {
                if (flat.getColumn(x, z) == WFlat.MATERIAL_NOT_SET) {
                    continue;
                }
                int sum = 0;
                int count = 0;
                for (int[] side : SIDES) {
                    Integer level = fixedGround.levelAt(x + side[0], z + side[1]);
                    if (level != null) {
                        sum += level;
                        count++;
                    }
                }
                if (count > 0) {
                    steps.add(new Step(x, z, (double) sum / count - flat.getLevel(x, z)));
                }
            }
        }
        return steps;
    }
}
