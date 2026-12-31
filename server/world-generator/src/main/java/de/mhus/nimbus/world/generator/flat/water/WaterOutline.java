package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.shared.utils.FastNoiseLite;
import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.water.WaterParameters.Point;

/** Irregular round shape in the world. It only depends on its parameters, so it is the same in all hexes. */
class WaterOutline {

    /** Higher for more and smaller bays around the shore. */
    private static final double BAYS = 0.6;
    /** Largest part of the radius a bay reaches with the highest irregularity. */
    private static final double DEPTH_OF_BAYS = 1.2;

    private static final double MIN_SHORE = 0.2;

    private final Point center;
    private final double radiusX;
    private final double radiusZ;
    private final double irregular;
    private final FastNoiseLite noise;

    /** @param irregular 0 for an ellipse, 1 for deep bays */
    WaterOutline(Point center, double sizeX, double sizeZ, double irregular, int seed) {
        this.center = center;
        this.radiusX = sizeX / 2;
        this.radiusZ = sizeZ / 2;
        this.irregular = irregular;
        noise = new FastNoiseLite(seed);
        noise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        noise.SetFractalType(FastNoiseLite.FractalType.FBm);
        noise.SetFractalOctaves(2);
        noise.SetFrequency(1);
    }

    /** Blocks to the shore, negative inside. */
    double distance(double worldX, double worldZ) {
        double dx = worldX - center.x();
        double dz = worldZ - center.z();
        double length = Math.hypot(dx, dz);
        if (length < 0.5) {
            return -Math.min(radiusX, radiusZ);
        }
        double relative = Math.hypot(dx / radiusX, dz / radiusZ);
        double shore = Math.max(
                MIN_SHORE,
                1
                        + DEPTH_OF_BAYS
                                * irregular
                                * noise.GetNoise((float) (dx / length * BAYS), (float) (dz / length * BAYS)));
        return length - length * shore / relative;
    }

    /** Area in the world. */
    Area area(int surroundings) {
        int reach = reach(surroundings);
        return new Area(center.x() - reach, center.z() - reach, 2 * reach + 1, 2 * reach + 1);
    }

    /** Distance from the center that contains the shape and its surroundings. */
    int reach(int surroundings) {
        return (int) Math.ceil(Math.max(radiusX, radiusZ) * (1 + DEPTH_OF_BAYS * irregular)) + surroundings;
    }
}
