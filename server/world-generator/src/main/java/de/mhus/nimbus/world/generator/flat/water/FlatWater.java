package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.flat.FlatMaterialService;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.Arrays;
import java.util.Set;

/** Where the water of a flat is: the sea, and water that stands above the ground as an extra block. */
public final class FlatWater {

    public static final int NONE = -1;

    private static final String DEFAULT_WATER = "n:w";
    private static final Set<String> WATER_BLOCKS = Set.of(DEFAULT_WATER, "n:o", "core:water", "w:5000");

    private final WFlat flat;
    private final int[] surfaces;

    public FlatWater(WFlat flat) {
        this.flat = flat;
        this.surfaces = new int[flat.getSizeX() * flat.getSizeZ()];
        Arrays.fill(surfaces, NONE);
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                if (flat.getLevel(x, z) < flat.getSeaLevel() && hasSea(flat.getColumn(x, z))) {
                    surfaces[x + z * flat.getSizeX()] = flat.getSeaLevel();
                }
            }
        }
        flat.getExtraBlocks().forEach((key, block) -> {
            if (isWater(flat, block)) {
                String[] position = key.split("/");
                int x = Integer.parseInt(position[0]);
                int z = Integer.parseInt(position[1]);
                int y = Integer.parseInt(position[2]);
                int index = x + z * flat.getSizeX();
                if (y > flat.getLevel(x, z)) {
                    surfaces[index] = Math.max(surfaces[index], y);
                }
            }
        });
    }

    private boolean hasSea(int column) {
        if (column == WFlat.MATERIAL_NOT_SET) {
            // The ground of a neighbor, its sea is only known by its height
            return true;
        }
        WFlat.MaterialDefinition material = flat.getMaterial(column);
        return material != null && material.isHasOcean();
    }

    /** Height of the water, {@link #NONE} if the column is dry or outside of the flat. */
    public int surfaceAt(int x, int z) {
        return x < 0 || z < 0 || x >= flat.getSizeX() || z >= flat.getSizeZ()
                ? NONE
                : surfaces[x + z * flat.getSizeX()];
    }

    /** The block for new water. */
    static String blockOf(WFlat flat) {
        WFlat.MaterialDefinition material = flat.getMaterial(FlatMaterialService.WATER);
        return material == null ? DEFAULT_WATER : material.getBlockDef();
    }

    public static boolean isFreshWater(String blockType) {
        return DEFAULT_WATER.equals(blockType);
    }

    static boolean isWater(WFlat flat, String block) {
        String type = typeOf(block);
        return WATER_BLOCKS.contains(type) || typeOf(blockOf(flat)).equals(type);
    }

    private static String typeOf(String block) {
        return BlockDef.of(block).map(BlockDef::getBlockTypeId).orElse(block);
    }
}
