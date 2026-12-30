package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.ChangedColumns;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainColumn;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Keeps paths and the ground of buildings when the flat below them is changed and exported again.
 *
 * <p>Protected columns are part of the hex, but have {@link WFlat#MATERIAL_NOT_SET} like the ones of the
 * neighbors: operations do not change them, and the export keeps their blocks and only closes their sides.
 */
@Service
@RequiredArgsConstructor
public class FlatProtectionService {

    private final WLayerService layerService;
    private final WLayerTerrainChangeService changeService;

    /**
     * Protect what users changed in the ground and the ground of all buildings, with the heights of the world.
     * Columns that are not used by them any more are given back to the flat.
     */
    public void protect(WFlat flat, WWorld world, GroundSurface surface) {
        if (flat.isProtectionDisabled()) {
            return;
        }
        Set<TerrainColumn> columns = findBuildingColumns(flat, world);
        columns.addAll(findUserChanges(flat).columns());
        columns.removeIf(column -> surface.findBlock(column) == null);
        assign(flat, world, surface, columns);
    }

    /** Give protected columns back to the flat, with the height and surface they have in the world. */
    public void release(WFlat flat, WWorld world, GroundSurface surface) {
        assign(flat, world, surface, Set.of());
    }

    private static void assign(WFlat flat, WWorld world, GroundSurface surface, Set<TerrainColumn> wanted) {
        byte[] columns = flat.getColumns().clone();
        byte[] levels = flat.getLevels().clone();
        HexArea hex = HexArea.of(flat, world);
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                int index = x + z * flat.getSizeX();
                TerrainColumn column = new TerrainColumn(flat.getMountX() + x, flat.getMountZ() + z);
                boolean isProtected = columns[index] == WFlat.MATERIAL_NOT_SET;
                boolean isWanted = wanted.contains(column);
                if (!isProtected && !isWanted || !hex.contains(x, z)) {
                    continue;
                }
                LayerBlock block = surface.findBlock(column);
                if (block != null) {
                    levels[index] = (byte) block.getBlock().getPosition().getY();
                }
                if (isWanted) {
                    columns[index] = WFlat.MATERIAL_NOT_SET;
                } else {
                    columns[index] = (byte)
                            (block == null
                                    ? WFlat.MATERIAL_NOT_SET_MUTABLE
                                    : flat.resolveBlock(FlatExportService.toBlockDef(block.getBlock())));
                }
            }
        }
        flat.setColumns(columns);
        flat.setLevels(levels);
    }

    /** Decides for columns of a flat whether they belong to its hex, in coordinates of the flat. */
    private record HexArea(int mountX, int mountZ, int centerX, int centerZ, int gridSize) {

        static HexArea of(WFlat flat, WWorld world) {
            int gridSize = world.getPublicData().getHexGridSize();
            int[] center = HexMathUtil.hexToCartesian(flat.getHexGrid(), gridSize);
            return new HexArea(
                    flat.getMountX(), flat.getMountZ(), center[0], center[1], gridSize + FlatCreateService.HEX_BORDER);
        }

        boolean contains(int x, int z) {
            return HexMathUtil.isPointInHex(mountX + x, mountZ + z, centerX, centerZ, gridSize);
        }
    }

    /** Heights of the protected columns, in coordinates of the flat. */
    public StepCloser.FixedGround findProtectedGround(WFlat flat, WWorld world) {
        HexArea hex = HexArea.of(flat, world);
        return (x, z) -> isProtected(flat, hex, x, z) ? flat.getLevel(x, z) : null;
    }

    public int countProtected(WFlat flat, WWorld world) {
        HexArea hex = HexArea.of(flat, world);
        int count = 0;
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                if (isProtected(flat, hex, x, z)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static boolean isProtected(WFlat flat, HexArea hex, int x, int z) {
        return flat.getColumnRobust(x, z) == WFlat.MATERIAL_NOT_SET && hex.contains(x, z);
    }

    /** Changes of the ground in the area of the flat that were not replaced by it. */
    public ChangedColumns findUserChanges(WFlat flat) {
        return changeService.findChangedColumns(
                flat.getLayerDataId(),
                flat.getSyncedAt(),
                new Bounds(
                        flat.getMountX(),
                        0,
                        flat.getMountZ(),
                        flat.getMountX() + flat.getSizeX() - 1,
                        255,
                        flat.getMountZ() + flat.getSizeZ() - 1));
    }

    private Set<TerrainColumn> findBuildingColumns(WFlat flat, WWorld world) {
        Set<TerrainColumn> columns = new HashSet<>();
        int epoch = flat.getEpoch() == null ? 0 : flat.getEpoch();
        for (WLayer layer : layerService.findEnabledByWorldId(world.getWorldId(), epoch)) {
            if (layer.getLayerType() != LayerType.MODEL) {
                continue;
            }
            Set<String> stored =
                    new HashSet<>(layerService.findTerrainChunkKeys(world.getWorldId(), layer.getLayerDataId()));
            findChunkKeys(flat, world).stream()
                    .filter(stored::contains)
                    .flatMap(key ->
                            layerService.loadTerrainChunk(world.getWorldId(), layer.getLayerDataId(), key).stream())
                    .flatMap(chunk -> chunk.getBlocks().stream())
                    .filter(block ->
                            block.getBlock() != null && block.getBlock().getPosition() != null)
                    .map(block -> block.getBlock().getPosition())
                    .forEach(position -> columns.add(new TerrainColumn(position.getX(), position.getZ())));
        }
        return columns;
    }

    private static Set<String> findChunkKeys(WFlat flat, WWorld world) {
        Set<String> keys = new HashSet<>();
        int lastX = world.getChunkX(flat.getMountX() + flat.getSizeX() - 1);
        int lastZ = world.getChunkZ(flat.getMountZ() + flat.getSizeZ() - 1);
        for (int x = world.getChunkX(flat.getMountX()); x <= lastX; x++) {
            for (int z = world.getChunkZ(flat.getMountZ()); z <= lastZ; z++) {
                keys.add(TypeUtil.toStringChunkCoord(x, z));
            }
        }
        return keys;
    }
}
