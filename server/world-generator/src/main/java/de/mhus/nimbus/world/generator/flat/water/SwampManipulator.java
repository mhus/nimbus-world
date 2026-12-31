package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.shared.utils.FastNoiseLite;
import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.water.WaterParameters.Point;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Turns an area into a swamp: flat wet ground with shallow pools. For a whole hex there is the biome swamp. */
@Component
public class SwampManipulator implements WaterOperation {

    private static final String CENTER = "center";
    private static final String SIZE_X = "sizeX";
    private static final String SIZE_Z = "sizeZ";
    private static final String WATER = "water";
    private static final String POOL_SIZE = "poolSize";
    private static final String DEPTH = "depth";
    private static final String LEVEL = "level";
    private static final String IRREGULAR = "irregular";
    private static final String TRANSITION = "transition";
    private static final String MUD = "mud";
    private static final String GROUND = "ground";
    private static final String MAX_CUT = "maxCut";
    private static final String MAX_DAM = "maxDam";

    private static final int DEFAULT_SIZE = 80;
    private static final double DEFAULT_WATER_SHARE = 0.4;
    private static final int DEFAULT_POOL_SIZE = 14;
    private static final int DEFAULT_DEPTH = 2;
    private static final double DEFAULT_IRREGULAR = 0.5;
    private static final int DEFAULT_TRANSITION = 10;
    private static final int DEFAULT_MAX_CUT = 8;
    private static final int DEFAULT_MAX_DAM = 4;
    private static final int SURROUNDINGS = 4;
    /** Highest hummocks above the water. */
    private static final int HUMMOCKS = 2;
    /** Beside a pool the ground is at least this much part of the swamp. */
    private static final double BESIDE_POOLS = 0.8;

    private static final String DEFAULT_MUD = "n:d";

    @Override
    public String getName() {
        return "swamp";
    }

    @Override
    public String getDescription() {
        return "Turn an area into a swamp: flat ground with many shallow pools and small hummocks, that runs out softly into the ground around it. Existing water stays. For a swamp on the border of two hexes run it in both with the parameters of the first result. For a whole hex use biome with swamp.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(CENTER, "Middle of the swamp in the world, \"x;z\""),
                FlatParameter.of(SIZE_X, "Size from west to east, 20 to 400", DEFAULT_SIZE),
                FlatParameter.of(SIZE_Z, "Size from south to north, default: sizeX"),
                FlatParameter.of(WATER, "Share of the pools, 0 to 0.9", DEFAULT_WATER_SHARE),
                FlatParameter.of(POOL_SIZE, "Typical size of a pool, 5 to 60", DEFAULT_POOL_SIZE),
                FlatParameter.of(DEPTH, "Depth of the pools, 1 to 6", DEFAULT_DEPTH),
                FlatParameter.of(LEVEL, "Height of the water, default: fits to the ground"),
                FlatParameter.of(
                        IRREGULAR, "Shape of the border, 0 for an ellipse to 1 for deep bays", DEFAULT_IRREGULAR),
                FlatParameter.of(
                        TRANSITION,
                        "Blocks at the border that lead up or down to the ground, 2 to 60",
                        DEFAULT_TRANSITION),
                FlatParameter.of(MUD, "Block of the pools and of the wet ground beside them", DEFAULT_MUD),
                FlatParameter.of(GROUND, "Block of the hummocks, default: the surface stays"),
                FlatParameter.of(MAX_CUT, "Fails if the ground is more than this above the water", DEFAULT_MAX_CUT),
                FlatParameter.of(MAX_DAM, "Fails if the ground is more than this below the water", DEFAULT_MAX_DAM),
                FlatParameter.seed());
    }

    /** Adds the height of the water, so that the swamp can be continued in the next hex. */
    @Override
    public Map<String, String> complete(WFlat flat, Map<String, String> parameters) {
        Map<String, String> complete = new HashMap<>(parameters);
        complete.put(
                LEVEL,
                String.valueOf(findLevel(flat, new FlatWater(flat), new Swamp(new WaterParameters(parameters)))));
        return complete;
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        Swamp swamp = new Swamp(new WaterParameters(parameters));
        FlatWater water = new FlatWater(flat);
        int surface = findLevel(flat, water, swamp);
        int mud = swamp.values.material(flat, MUD, DEFAULT_MUD);
        Integer ground = swamp.values.material(flat, GROUND, null);
        String waterBlock = FlatWater.blockOf(flat);
        for (int localZ = 0; localZ < flat.getSizeZ(); localZ++) {
            for (int localX = 0; localX < flat.getSizeX(); localX++) {
                int column = flat.getColumn(localX, localZ);
                double share = swamp.shareAt(flat.getMountX() + localX, flat.getMountZ() + localZ);
                if (share <= 0
                        || column == WFlat.MATERIAL_NOT_SET
                        || column == WFlat.MATERIAL_NOT_SET_MUTABLE
                        || water.surfaceAt(localX, localZ) != FlatWater.NONE) {
                    continue;
                }
                double height = swamp.heightAt(flat.getMountX() + localX, flat.getMountZ() + localZ);
                int level = flat.getLevel(localX, localZ);
                if (share >= BESIDE_POOLS) {
                    requireLimits(flat, swamp, localX, localZ, level, surface);
                }
                if (share == 1 && height < 0) {
                    flat.setLevel(localX, localZ, Math.max(1, surface - swamp.depthOf(height)));
                    flat.setColumn(localX, localZ, mud);
                    if (surface > flat.getSeaLevel()) {
                        flat.setExtraBlock(localX, surface, localZ, waterBlock);
                    }
                    continue;
                }
                int hummock = (int) Math.round(Math.clamp(height * 2, 0, 1) * HUMMOCKS);
                double shaped = level + (surface + hummock - level) * share;
                flat.setLevel(
                        localX, localZ, (int) Math.round(share >= BESIDE_POOLS ? Math.max(surface, shaped) : shaped));
                if (share >= BESIDE_POOLS && hummock == 0) {
                    flat.setColumn(localX, localZ, mud);
                } else if (ground != null && share >= 0.5) {
                    flat.setColumn(localX, localZ, ground);
                }
            }
        }
    }

    @Override
    public Area findArea(Map<String, String> parameters) {
        return new Swamp(new WaterParameters(parameters)).outline.area(SURROUNDINGS);
    }

    private static void requireLimits(WFlat flat, Swamp swamp, int x, int z, int level, int surface) {
        String place = (flat.getMountX() + x) + ";" + (flat.getMountZ() + z);
        if (level > surface + swamp.values.integer(MAX_CUT, DEFAULT_MAX_CUT, 0, 200)) {
            throw new IllegalArgumentException("The ground at " + place + " is " + (level - surface)
                    + " blocks above the water. Choose a flatter place, another level or a higher maxCut");
        }
        if (level < surface - swamp.values.integer(MAX_DAM, DEFAULT_MAX_DAM, 0, 200)) {
            throw new IllegalArgumentException("The ground at " + place + " is " + (surface - level)
                    + " blocks below the water. Choose a flatter place, another level or a higher maxDam");
        }
    }

    private static int findLevel(WFlat flat, FlatWater water, Swamp swamp) {
        Integer level = swamp.values.level(flat, LEVEL);
        if (level != null) {
            return level;
        }
        List<Integer> grounds = new ArrayList<>();
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                if (swamp.shareAt(flat.getMountX() + x, flat.getMountZ() + z) >= BESIDE_POOLS) {
                    Integer bank = WaterBed.bankLevel(flat, water, x, z);
                    if (bank != null) {
                        grounds.add(bank);
                    }
                }
            }
        }
        Integer surface = WaterBed.surfaceFor(flat, grounds);
        if (surface == null) {
            throw new IllegalArgumentException("The swamp is not in this hex, or there is no ground");
        }
        return surface;
    }

    /** Shape of the swamp in world coordinates, independent of the flat. */
    private static final class Swamp {

        private final WaterParameters values;
        private final WaterOutline outline;
        private final FastNoiseLite noise;
        private final int transition;
        private final int depth;
        private final double waterLine;

        private Swamp(WaterParameters values) {
            this.values = values;
            Point center = values.point(CENTER);
            double width = values.number(SIZE_X, DEFAULT_SIZE, 20, 400);
            outline = new WaterOutline(
                    center,
                    width,
                    values.number(SIZE_Z, width, 20, 400),
                    values.number(IRREGULAR, DEFAULT_IRREGULAR, 0, 1),
                    values.seed());
            transition = values.integer(TRANSITION, DEFAULT_TRANSITION, 2, 60);
            depth = values.integer(DEPTH, DEFAULT_DEPTH, 1, 6);
            noise = new FastNoiseLite(values.seed() + 1);
            noise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
            noise.SetFractalType(FastNoiseLite.FractalType.FBm);
            noise.SetFractalOctaves(3);
            noise.SetFrequency((float) (0.5 / values.number(POOL_SIZE, DEFAULT_POOL_SIZE, 5, 60)));
            waterLine = findWaterLine(center, values.number(WATER, DEFAULT_WATER_SHARE, 0, 0.9));
        }

        /** The noise that is below this value covers the wanted share. */
        private double findWaterLine(Point center, double share) {
            int reach = outline.reach(0);
            double[] heights = new double[(2 * reach + 1) * (2 * reach + 1)];
            int count = 0;
            for (int z = center.z() - reach; z <= center.z() + reach; z++) {
                for (int x = center.x() - reach; x <= center.x() + reach; x++) {
                    if (shareAt(x, z) == 1) {
                        heights[count++] = noise.GetNoise(x, z);
                    }
                }
            }
            if (count == 0) {
                throw new IllegalArgumentException("The swamp is too small for its transition");
            }
            Arrays.sort(heights, 0, count);
            return heights[(int) (count * share)];
        }

        /** 1 in the swamp, less at its border, 0 outside. */
        private double shareAt(int worldX, int worldZ) {
            return WaterBed.smooth(-outline.distance(worldX, worldZ) / transition);
        }

        /** Height above the water in no special unit, negative for pools. */
        private double heightAt(int worldX, int worldZ) {
            return noise.GetNoise(worldX, worldZ) - waterLine;
        }

        private int depthOf(double height) {
            return 1 + (int) Math.round((depth - 1) * Math.clamp(-height * 4, 0, 1));
        }
    }
}
