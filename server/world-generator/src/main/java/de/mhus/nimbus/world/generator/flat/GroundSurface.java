package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainColumn;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;

/**
 * The surface of a GROUND layer as it is stored, the rendered chunks may be older. Every chunk is read only once,
 * so use a new instance after changes.
 */
@RequiredArgsConstructor
public class GroundSurface {

    private static final String BEDROCK = "n:b";

    private final WLayerService layerService;
    private final WWorld world;
    private final WLayer layer;
    private final Map<String, Map<TerrainColumn, GroundColumn>> chunks = new HashMap<>();

    /**
     * @param top   upper end of the ground
     * @param above what is above it by height, e.g. water or a bridge
     */
    record GroundColumn(LayerBlock top, SortedMap<Integer, LayerBlock> above) {

        int level() {
            return top.getBlock().getPosition().getY();
        }
    }

    /** @return null if there is no ground */
    GroundColumn findColumn(TerrainColumn column) {
        return chunks.computeIfAbsent(
                        TypeUtil.toStringChunkCoord(world.getChunkX(column.x()), world.getChunkZ(column.z())),
                        this::load)
                .get(column);
    }

    /**
     * The upper end of the ground. What floats above it is ignored, e.g. a bridge or the water of a lake.
     *
     * @return null if there is no ground
     */
    public LayerBlock findBlock(TerrainColumn column) {
        GroundColumn ground = findColumn(column);
        return ground == null ? null : ground.top();
    }

    /** @return null if there is no ground */
    public Integer findLevel(int x, int z) {
        GroundColumn ground = findColumn(new TerrainColumn(x, z));
        return ground == null ? null : ground.level();
    }

    /** The ground around the hex of a flat on some of its sides, in coordinates of the flat. */
    public StepCloser.FixedGround around(WFlat flat, Set<WHexGrid.EDGE> sides) {
        HexArea hex = HexArea.of(flat, world);
        return (x, z) -> hex.contains(x, z) || !sides.contains(hex.sideOf(x, z))
                ? null
                : findLevel(flat.getMountX() + x, flat.getMountZ() + z);
    }

    private Map<TerrainColumn, GroundColumn> load(String chunkKey) {
        List<LayerBlock> blocks = layerService
                .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey)
                .map(chunk -> chunk.getBlocks())
                .orElseGet(List::of);
        Map<TerrainColumn, TreeMap<Integer, LayerBlock>> columns = new HashMap<>();
        for (LayerBlock block : blocks) {
            if (block.getBlock() == null || block.getBlock().getPosition() == null) {
                continue;
            }
            var position = block.getBlock().getPosition();
            columns.computeIfAbsent(new TerrainColumn(position.getX(), position.getZ()), column -> new TreeMap<>())
                    .put(position.getY(), block);
        }
        Map<TerrainColumn, GroundColumn> surface = new HashMap<>();
        columns.forEach((column, levels) -> {
            Integer top = findTop(levels);
            if (top != null) {
                surface.put(column, new GroundColumn(levels.get(top), levels.tailMap(top, false)));
            }
        });
        return surface;
    }

    /**
     * Top of the lowest blocks that are not interrupted. Bedrock with other ground above it is left over from the
     * closed sides of a neighbor, so the ground above it counts.
     *
     * @return null if there is only water
     */
    private static Integer findTop(TreeMap<Integer, LayerBlock> levels) {
        Integer bedrock = null;
        for (int start : levels.keySet()) {
            if (isWater(levels.get(start)) || levels.containsKey(start - 1) && !isWater(levels.get(start - 1))) {
                continue;
            }
            int top = findEnd(levels, start);
            if (!BEDROCK.equals(typeOf(levels.get(top)))) {
                return top;
            }
            bedrock = bedrock == null ? top : bedrock;
        }
        return bedrock;
    }

    private static int findEnd(TreeMap<Integer, LayerBlock> levels, int start) {
        int top = start;
        while (true) {
            LayerBlock next = levels.get(top + 1);
            if (next != null && !isWater(next)) {
                top++;
            } else if (next != null
                    && levels.containsKey(top + 2)
                    && typeOf(levels.get(top)).equals(typeOf(levels.get(top + 2)))) {
                // Water in the side of a slope
                top += 2;
            } else {
                return top;
            }
        }
    }

    private static boolean isWater(LayerBlock block) {
        return FlatExportService.isWaterBlockTypeId(typeOf(block));
    }

    private static String typeOf(LayerBlock block) {
        return block.getBlock().getBlockTypeId();
    }
}
