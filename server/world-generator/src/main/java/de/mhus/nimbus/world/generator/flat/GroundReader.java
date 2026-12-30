package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.flat.GroundSurface.GroundColumn;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainColumn;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Reads columns of the world into a flat: height, surface and what is above it. The changes are collected, they are
 * in the flat after {@link #finish()}.
 */
class GroundReader {

    private final WFlat flat;
    private final GroundSurface surface;
    private final byte[] levels;
    private final byte[] columns;
    private final Set<Integer> replaced = new HashSet<>();
    private final Map<String, String> extraBlocks = new HashMap<>();
    private final Map<String, Integer> materials = new HashMap<>();
    private final Map<String, String> blockKeys = new HashMap<>();

    GroundReader(WFlat flat, GroundSurface surface) {
        this.flat = flat;
        this.surface = surface;
        this.levels = flat.getLevels().clone();
        this.columns = flat.getColumns().clone();
    }

    /** Take over the ground of the whole hex as it is in the world, without any protection. */
    static void readHex(WFlat flat, WWorld world, GroundSurface surface) {
        GroundReader reader = new GroundReader(flat, surface);
        HexArea hex = HexArea.of(flat, world);
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                if (hex.contains(x, z)) {
                    reader.read(x, z);
                }
            }
        }
        reader.finish();
    }

    boolean isLocked(int x, int z) {
        return columns[index(x, z)] == WFlat.MATERIAL_NOT_SET;
    }

    /** The flat can not change the column any more, it only shows the height of the world. */
    void lock(int x, int z) {
        GroundColumn ground = findGround(x, z);
        if (ground != null) {
            levels[index(x, z)] = (byte) ground.level();
        }
        columns[index(x, z)] = WFlat.MATERIAL_NOT_SET;
    }

    /** Take over the column from the world, it can be changed then. Without ground it is not shaped yet. */
    void read(int x, int z) {
        GroundColumn ground = findGround(x, z);
        int index = index(x, z);
        replaced.add(index);
        if (ground == null) {
            columns[index] = (byte) WFlat.MATERIAL_NOT_SET_MUTABLE;
            return;
        }
        levels[index] = (byte) ground.level();
        columns[index] = materials
                .computeIfAbsent(FlatExportService.toBlockDef(ground.top().getBlock()), flat::resolveBlock)
                .byteValue();
        ground.above().forEach((y, block) -> {
            if (!isSea(y, block.getBlock().getBlockTypeId())) {
                extraBlocks.put(x + "/" + z + "/" + y, FlatExportService.toBlockDef(block.getBlock()));
            }
        });
    }

    void finish() {
        flat.setLevels(levels);
        flat.setColumns(columns);
        flat.getExtraBlocks().keySet().removeIf(key -> {
            String[] position = key.split("/");
            return replaced.contains(index(Integer.parseInt(position[0]), Integer.parseInt(position[1])));
        });
        flat.getExtraBlocks().putAll(extraBlocks);
    }

    /**
     * Columns the export can leave as they are: they and all columns around them look the same in the flat and in the
     * world.
     */
    BitSet findUnchanged() {
        Map<Integer, Map<Integer, String>> above = new HashMap<>();
        flat.getExtraBlocks().forEach((key, block) -> {
            String[] position = key.split("/");
            int y = Integer.parseInt(position[2]);
            if (!isSea(y, block)) {
                above.computeIfAbsent(
                                index(Integer.parseInt(position[0]), Integer.parseInt(position[1])),
                                index -> new HashMap<>())
                        .put(y, toKey(block));
            }
        });
        BitSet same = new BitSet(levels.length);
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                same.set(index(x, z), isSame(x, z, above.getOrDefault(index(x, z), Map.of())));
            }
        }
        BitSet unchanged = new BitSet(levels.length);
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                unchanged.set(index(x, z), isSameAround(same, x, z));
            }
        }
        return unchanged;
    }

    private boolean isSameAround(BitSet same, int x, int z) {
        for (int nearX = Math.max(0, x - 1); nearX <= Math.min(flat.getSizeX() - 1, x + 1); nearX++) {
            for (int nearZ = Math.max(0, z - 1); nearZ <= Math.min(flat.getSizeZ() - 1, z + 1); nearZ++) {
                if (!same.get(index(nearX, nearZ))) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean isSame(int x, int z, Map<Integer, String> above) {
        int column = flat.getColumn(x, z);
        if (column == WFlat.MATERIAL_NOT_SET || column == WFlat.MATERIAL_NOT_SET_MUTABLE) {
            return true;
        }
        GroundColumn ground = findGround(x, z);
        WFlat.MaterialDefinition material = flat.getMaterial(column);
        if (ground == null
                || material == null
                || ground.level() != flat.getLevel(x, z)
                || !toKey(material.getBlockDef()).equals(toKey(ground.top()))) {
            return false;
        }
        Map<Integer, String> aboveInWorld = new HashMap<>();
        ground.above().forEach((y, block) -> {
            if (!isSea(y, block.getBlock().getBlockTypeId())) {
                aboveInWorld.put(y, toKey(block));
            }
        });
        return above.equals(aboveInWorld);
    }

    /** The export adds the sea itself. */
    private boolean isSea(int y, String block) {
        return y == flat.getSeaLevel() && toKey(block).equals(toKey(flat.getSeaBlockId()));
    }

    private String toKey(LayerBlock block) {
        return toKey(FlatExportService.toBlockDef(block.getBlock()));
    }

    /** The same for all ways to write a block, e.g. with and without the default status. */
    private String toKey(String blockDef) {
        return blockKeys.computeIfAbsent(
                blockDef,
                text -> BlockDef.of(text)
                        .map(block -> block.getBlockTypeId()
                                + (BlockUtil.isStatusDefault(block.getState()) ? "" : "@s:" + block.getState()))
                        .orElse(text));
    }

    private GroundColumn findGround(int x, int z) {
        return surface.findColumn(new TerrainColumn(flat.getMountX() + x, flat.getMountZ() + z));
    }

    private int index(int x, int z) {
        return x + z * flat.getSizeX();
    }
}
