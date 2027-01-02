package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects the columns of a river or lake with their banks and shapes the ground for them, so that the water does not
 * run out. Columns that belong to neighbors, paths or buildings stay as they are.
 */
class WaterBed {

    /** Banks up to this distance touch the water, also at corners. */
    static final double TOUCHING = 1.5;

    private static final int NONE = -1;
    private static final int MIN_FALL = 2;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final double SURFACE_WIDTH = 2.5;
    private static final double LOW_SHARE = 0.25;

    private final WFlat flat;
    private final FlatWater water;
    private final Limits limits;

    private final int[] surfaces;
    private final int[] depths;
    private final double[] nearestWater;
    private final int[] bankSurfaces;
    private final double[] bankDistances;

    /**
     * @param bankWidth blocks over which the ground runs out to the height it had
     * @param maxCut    how far the ground may be above the water
     * @param maxDam    how far the ground may be below the water
     */
    record Limits(int bankWidth, int maxCut, int maxDam) {}

    WaterBed(WFlat flat, FlatWater water, Limits limits) {
        this.flat = flat;
        this.water = water;
        this.limits = limits;
        int size = flat.getSizeX() * flat.getSizeZ();
        surfaces = filled(size);
        depths = new int[size];
        bankSurfaces = filled(size);
        nearestWater = new double[size];
        bankDistances = new double[size];
        Arrays.fill(nearestWater, Double.MAX_VALUE);
        Arrays.fill(bankDistances, Double.MAX_VALUE);
    }

    private static int[] filled(int size) {
        int[] values = new int[size];
        Arrays.fill(values, NONE);
        return values;
    }

    /**
     * Water in a column.
     *
     * @param distance to the middle of the water, the nearest one decides
     */
    void addWater(int x, int z, double distance, int surface, int depth) {
        if (!isInside(x, z)) {
            return;
        }
        int index = index(x, z);
        if (distance < nearestWater[index]) {
            nearestWater[index] = distance;
            surfaces[index] = surface;
            depths[index] = depth;
        }
    }

    /**
     * Column beside the water.
     *
     * @param distance to the edge of the water, the nearest one decides
     */
    void addBank(int x, int z, double distance, int surface) {
        if (!isInside(x, z) || distance > limits.bankWidth() && distance > TOUCHING) {
            return;
        }
        int index = index(x, z);
        if (distance < bankDistances[index]) {
            bankDistances[index] = distance;
            bankSurfaces[index] = surface;
        }
    }

    /**
     * @param bed  material below the water
     * @param bank material beside the water, null to keep the surface
     */
    void apply(int bed, Integer bank) {
        String waterBlock = FlatWater.blockOf(flat);
        Map<Integer, List<String>> oldWater = findWater();
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                int index = index(x, z);
                if (flat.getColumn(x, z) == WFlat.MATERIAL_NOT_SET) {
                    continue;
                }
                if (surfaces[index] != NONE) {
                    dig(x, z, index, bed, waterBlock, oldWater.getOrDefault(index, List.of()));
                } else if (bankSurfaces[index] != NONE) {
                    shapeBank(x, z, index, bank);
                }
            }
        }
    }

    /** Keys of the extra blocks with water by column. */
    private Map<Integer, List<String>> findWater() {
        Map<Integer, List<String>> keys = new HashMap<>();
        flat.getExtraBlocks().forEach((key, block) -> {
            if (FlatWater.isWater(flat, block)) {
                String[] position = key.split("/");
                int column = index(Integer.parseInt(position[0]), Integer.parseInt(position[1]));
                keys.computeIfAbsent(column, any -> new ArrayList<>()).add(key);
            }
        });
        return keys;
    }

    /** @param oldWater keys of the extra blocks that were water in this column */
    private void dig(int x, int z, int index, int bed, String waterBlock, List<String> oldWater) {
        int surface = surfaces[index];
        int bottom = Math.max(1, surface - depths[index]);
        int fall = findFall(x, z, surface);
        boolean shaped = flat.getColumn(x, z) != WFlat.MATERIAL_NOT_SET_MUTABLE;
        int level = flat.getLevel(x, z);
        if (shaped) {
            requireLimits(x, z, level, surface);
            if (water.surfaceAt(x, z) == surface && level <= bottom && fall == surface) {
                return;
            }
        }
        oldWater.forEach(flat.getExtraBlocks()::remove);
        flat.setLevel(x, z, shaped ? Math.min(level, bottom) : bottom);
        if (!shaped || fall == surface) {
            // Behind a waterfall the rock stays
            flat.setColumn(x, z, bed);
        }
        // The sea is added by the material
        for (int y = Math.max(surface, flat.getSeaLevel() + 1); y <= fall; y++) {
            flat.setExtraBlock(x, y, z, waterBlock);
        }
    }

    private void shapeBank(int x, int z, int index, Integer material) {
        if (flat.getColumn(x, z) == WFlat.MATERIAL_NOT_SET_MUTABLE || water.surfaceAt(x, z) != FlatWater.NONE) {
            return;
        }
        int level = flat.getLevel(x, z);
        int surface = bankSurfaces[index];
        double distance = bankDistances[index];
        double share = smooth(distance / (limits.bankWidth() + 1.0));
        double shaped = level;
        if (level > surface + 1) {
            shaped = surface + 1 + (level - surface - 1) * share;
        } else if (level < surface) {
            shaped = surface + (level - surface) * share;
        }
        int held = findAdjacentSurface(x, z);
        if (held != NONE) {
            if (level < surface - limits.maxDam()) {
                throw new IllegalArgumentException("The water would run out at " + place(x, z) + ": it is at " + surface
                        + ", the ground at " + level
                        + ". Use a lower level, another place or shape, or a higher maxDam");
            }
            shaped = Math.max(shaped, held);
        }
        flat.setLevel(x, z, (int) Math.round(shaped));
        if (material != null && distance <= SURFACE_WIDTH) {
            flat.setColumn(x, z, material);
        }
    }

    /** Upper end of the water that falls down from the water beside, the surface if it is only a step. */
    private int findFall(int x, int z, int surface) {
        int highest = surface;
        for (int[] side : SIDES) {
            if (isInside(x + side[0], z + side[1])) {
                highest = Math.max(highest, surfaces[index(x + side[0], z + side[1])]);
            }
        }
        return highest - surface < MIN_FALL ? surface : highest;
    }

    /** Highest new water beside a column, also at its corners. */
    private int findAdjacentSurface(int x, int z) {
        int highest = NONE;
        for (int nearX = Math.max(0, x - 1); nearX <= Math.min(flat.getSizeX() - 1, x + 1); nearX++) {
            for (int nearZ = Math.max(0, z - 1); nearZ <= Math.min(flat.getSizeZ() - 1, z + 1); nearZ++) {
                highest = Math.max(highest, surfaces[index(nearX, nearZ)]);
            }
        }
        return highest;
    }

    private void requireLimits(int x, int z, int level, int surface) {
        if (level > surface + limits.maxCut()) {
            throw new IllegalArgumentException("The ground at " + place(x, z) + " is " + (level - surface)
                    + " blocks above the water, which can not flow uphill. Go around it, or use a higher maxCut");
        }
    }

    private String place(int x, int z) {
        return (flat.getMountX() + x) + ";" + (flat.getMountZ() + z);
    }

    private boolean isInside(int x, int z) {
        return x >= 0 && z >= 0 && x < flat.getSizeX() && z < flat.getSizeZ();
    }

    private int index(int x, int z) {
        return x + z * flat.getSizeX();
    }

    static double smooth(double value) {
        double t = Math.clamp(value, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /**
     * Height of the lowest bank a column could be for water beside it. Water that is already there counts as if it was
     * held by a bank, so that new water has the same height.
     *
     * @return null if there is no ground
     */
    static Integer bankLevel(WFlat flat, FlatWater water, int x, int z) {
        int level = flat.getLevelRobust(x, z);
        if (level < 1 || flat.getColumn(x, z) == WFlat.MATERIAL_NOT_SET_MUTABLE) {
            return null;
        }
        int surface = water.surfaceAt(x, z);
        return surface == FlatWater.NONE ? level : surface + 1;
    }

    /** Water that fits to these banks: single holes do not count, they are filled. */
    static Integer surfaceFor(WFlat flat, List<Integer> banks) {
        if (banks.isEmpty()) {
            return null;
        }
        List<Integer> sorted = banks.stream().sorted().toList();
        return Math.max(flat.getSeaLevel(), sorted.get((int) (sorted.size() * LOW_SHARE)) - 1);
    }
}
