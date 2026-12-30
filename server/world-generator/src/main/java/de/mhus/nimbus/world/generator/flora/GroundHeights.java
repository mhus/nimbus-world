package de.mhus.nimbus.world.generator.flora;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.flat.FlatExportService;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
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
 * Heights of ground and water where plants and animals are placed. Every chunk is read only once, so use a new
 * instance after changes.
 */
@RequiredArgsConstructor
public class GroundHeights {

    private static final int NO_WATER = -1;

    private final WLayerService layerService;
    private final WWorld world;
    /** null if the world has no ground, then all of it has the default height. */
    private final WLayer layer;

    private final Map<String, Chunk> chunks = new HashMap<>();

    private record Chunk(Map<String, int[]> heightData, Map<TerrainColumn, TreeMap<Integer, LayerBlock>> columns) {}

    /** The highest block that is not water is the ground. */
    public HeightDataDto find(int x, int z) {
        Chunk chunk = findChunk(x, z);
        int[] stored = chunk.heightData().get(x + "," + z);
        if (stored != null && stored.length >= 2) {
            return new HeightDataDto(stored[0], stored[1], stored.length > 2 ? stored[2] : null);
        }
        int ground = Integer.MIN_VALUE;
        int water = NO_WATER;
        for (LayerBlock block : findColumn(chunk, x, z).values()) {
            int y = block.getBlock().getPosition().getY();
            if (FlatExportService.isWaterBlockTypeId(block.getBlock().getBlockTypeId())) {
                water = y;
            } else {
                ground = y;
            }
        }
        if (ground == Integer.MIN_VALUE) {
            // Water without a known bottom, nothing can stand on it
            return water == NO_WATER
                    ? new HeightDataDto(world.getGroundLevel(), NO_WATER, null)
                    : new HeightDataDto(Math.min(world.getGroundLevel(), water - 1), water, null);
        }
        return new HeightDataDto(ground, water > ground ? water : NO_WATER, null);
    }

    /** @return null if there is no block */
    public LayerBlock findBlock(int x, int y, int z) {
        return findColumn(findChunk(x, z), x, z).get(y);
    }

    private static TreeMap<Integer, LayerBlock> findColumn(Chunk chunk, int x, int z) {
        return chunk.columns().getOrDefault(new TerrainColumn(x, z), new TreeMap<>());
    }

    private Chunk findChunk(int x, int z) {
        return chunks.computeIfAbsent(
                TypeUtil.toStringChunkCoord(world.getChunkX(x), world.getChunkZ(z)), this::loadChunk);
    }

    private Chunk loadChunk(String chunkKey) {
        LayerChunkData data = layer == null
                ? null
                : layerService
                        .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey)
                        .orElse(null);
        if (data == null) {
            return new Chunk(Map.of(), Map.of());
        }
        Map<TerrainColumn, TreeMap<Integer, LayerBlock>> columns = new HashMap<>();
        for (LayerBlock block : data.getBlocks() == null ? List.<LayerBlock>of() : data.getBlocks()) {
            if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                var position = block.getBlock().getPosition();
                columns.computeIfAbsent(new TerrainColumn(position.getX(), position.getZ()), column -> new TreeMap<>())
                        .put(position.getY(), block);
            }
        }
        return new Chunk(data.getHeightData() == null ? Map.of() : data.getHeightData(), columns);
    }
}
