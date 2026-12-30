package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainColumn;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;

/**
 * The surface of a GROUND layer as it is stored, the rendered chunks may be older. Every chunk is read only once,
 * so use a new instance after changes.
 */
@RequiredArgsConstructor
public class GroundSurface {

    private final WLayerService layerService;
    private final WWorld world;
    private final WLayer layer;
    private final Map<String, Map<TerrainColumn, LayerBlock>> chunks = new HashMap<>();

    /**
     * The upper end of the ground. What floats above it is ignored, e.g. a bridge or the water of a lake.
     *
     * @return null if there is no ground
     */
    public LayerBlock findBlock(TerrainColumn column) {
        return chunks.computeIfAbsent(
                        TypeUtil.toStringChunkCoord(world.getChunkX(column.x()), world.getChunkZ(column.z())),
                        this::load)
                .get(column);
    }

    /** @return null if there is no ground */
    public Integer findLevel(int x, int z) {
        LayerBlock block = findBlock(new TerrainColumn(x, z));
        return block == null ? null : block.getBlock().getPosition().getY();
    }

    private Map<TerrainColumn, LayerBlock> load(String chunkKey) {
        List<LayerBlock> blocks = layerService
                .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey)
                .map(chunk -> chunk.getBlocks())
                .orElseGet(List::of);
        Map<TerrainColumn, TreeMap<Integer, LayerBlock>> columns = new HashMap<>();
        for (LayerBlock block : blocks) {
            if (block.getBlock() == null
                    || block.getBlock().getPosition() == null
                    || FlatExportService.isWaterBlockTypeId(block.getBlock().getBlockTypeId())) {
                continue;
            }
            var position = block.getBlock().getPosition();
            columns.computeIfAbsent(new TerrainColumn(position.getX(), position.getZ()), column -> new TreeMap<>())
                    .put(position.getY(), block);
        }
        Map<TerrainColumn, LayerBlock> surface = new HashMap<>();
        columns.forEach((column, levels) -> surface.put(column, findTop(levels)));
        return surface;
    }

    private static LayerBlock findTop(TreeMap<Integer, LayerBlock> levels) {
        int top = levels.firstKey();
        while (levels.containsKey(top + 1)) {
            top++;
        }
        return levels.get(top);
    }
}
