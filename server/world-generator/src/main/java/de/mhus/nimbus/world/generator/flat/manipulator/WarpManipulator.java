package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.shared.utils.CastUtil;
import de.mhus.nimbus.shared.utils.FastNoiseLite;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatMaterialService;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.generator.WFlatState;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Shifts the terrain sideways by noise, so that straight lines such as a coast along the edge of a hex wind.
 * The noise depends on the place in the world: hexes with the same parameters fit together if all of them start from
 * the ground before the change.
 */
@Component
public class WarpManipulator implements FlatManipulator {

    public static final String NAME = "warp";
    private static final String PARAM_AMOUNT = "amount";
    private static final String PARAM_SCALE = "scale";

    private static final int DEFAULT_AMOUNT = 25;
    private static final int MAX_AMOUNT = 60;
    private static final int DEFAULT_SCALE = 80;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Shift the terrain sideways in waves, so that straight lines such as a coast along the edge of a hex wind. For a coast open the flats of the land and of the sea first, then run it on all of them with the same parameters and seed, and export them at last. Lakes and rivers stay where they are.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(
                        PARAM_AMOUNT,
                        "How strong it is shifted, 1 to " + MAX_AMOUNT
                                + ". In the flat of a hex never further than the ground around the hex it knows",
                        DEFAULT_AMOUNT),
                FlatParameter.of(PARAM_SCALE, "Size of the waves in blocks, 10 to 400", DEFAULT_SCALE),
                FlatParameter.seed());
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        int amount = Math.clamp(CastUtil.toint(parameters.get(PARAM_AMOUNT), DEFAULT_AMOUNT), 1, MAX_AMOUNT);
        int scale = Math.clamp(CastUtil.toint(parameters.get(PARAM_SCALE), DEFAULT_SCALE), 10, 400);
        int seed = (int) CastUtil.tolong(parameters.get(FlatParameter.SEED), System.currentTimeMillis());
        FastNoiseLite shiftX = noise(seed, scale);
        FastNoiseLite shiftZ = noise(seed + 1, scale);

        int reach = flat.getHexGrid() == null ? amount : Math.min(amount, findMargin(flat));

        WFlatState before = flat.state();
        Set<Long> withWater = before.extraBlocks().keySet().stream()
                .map(key -> key.split("/"))
                .map(position -> index(flat, Integer.parseInt(position[0]), Integer.parseInt(position[1])))
                .collect(Collectors.toSet());

        for (int localX = x; localX < x + sizeX; localX++) {
            for (int localZ = z; localZ < z + sizeZ; localZ++) {
                if (!flat.isColumnSet(localX, localZ) || withWater.contains(index(flat, localX, localZ))) {
                    continue;
                }
                float worldX = flat.getMountX() + localX;
                float worldZ = flat.getMountZ() + localZ;
                int fromX = Math.clamp(
                        localX + shift(shiftX.GetNoise(worldX, worldZ), amount, reach), 0, flat.getSizeX() - 1);
                int fromZ = Math.clamp(
                        localZ + shift(shiftZ.GetNoise(worldX, worldZ), amount, reach), 0, flat.getSizeZ() - 1);
                int from = (int) index(flat, fromX, fromZ);
                int level = Byte.toUnsignedInt(before.levels()[from]);
                if (level == WFlat.LEVEL_NOT_SET || withWater.contains((long) from)) {
                    continue;
                }
                flat.setLevel(localX, localZ, level);
                flat.setColumn(localX, localZ, surfaceOf(flat, before, from, level));
            }
        }
    }

    private static int shift(float noise, int amount, int reach) {
        return Math.clamp(Math.round(noise * amount), -reach, reach);
    }

    /**
     * Columns the flat knows around its hex. The neighbor cuts larger shifts off in the same way, if each flat used
     * its last column instead there would be steps between the hexes.
     */
    private static int findMargin(WFlat flat) {
        int minX = flat.getSizeX();
        int minZ = flat.getSizeZ();
        int maxX = -1;
        int maxZ = -1;
        for (int localX = 0; localX < flat.getSizeX(); localX++) {
            for (int localZ = 0; localZ < flat.getSizeZ(); localZ++) {
                if (flat.isColumnSet(localX, localZ)) {
                    minX = Math.min(minX, localX);
                    maxX = Math.max(maxX, localX);
                    minZ = Math.min(minZ, localZ);
                    maxZ = Math.max(maxZ, localZ);
                }
            }
        }
        return maxX < 0
                ? 0
                : Math.min(Math.min(minX, flat.getSizeX() - 1 - maxX), Math.min(minZ, flat.getSizeZ() - 1 - maxZ));
    }

    private static long index(WFlat flat, int x, int z) {
        return x + (long) z * flat.getSizeX();
    }

    /** The surface of the neighbors is not known. */
    private static int surfaceOf(WFlat flat, WFlatState before, int from, int level) {
        int material = Byte.toUnsignedInt(before.columns()[from]);
        if (material != WFlat.MATERIAL_NOT_SET && material != WFlat.MATERIAL_NOT_SET_MUTABLE) {
            return material;
        }
        return level <= flat.getSeaLevel() ? FlatMaterialService.SAND : FlatMaterialService.GRASS;
    }

    private static FastNoiseLite noise(int seed, int scale) {
        FastNoiseLite noise = new FastNoiseLite(seed);
        noise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        noise.SetFractalType(FastNoiseLite.FractalType.FBm);
        noise.SetFractalOctaves(3);
        noise.SetFrequency(1f / scale);
        return noise;
    }
}
