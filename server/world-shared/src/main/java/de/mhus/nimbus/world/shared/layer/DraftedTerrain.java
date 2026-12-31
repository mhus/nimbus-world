package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;

/** Content of a GROUND layer as editors see it: the stored chunks with the uncommitted blocks. */
public class DraftedTerrain {

    private final WLayerService layerService;
    private final WLayer layer;
    private final WWorld world;
    private final Map<String, List<LayerBlock>> drafts = new HashMap<>();

    DraftedTerrain(WLayerService layerService, WLayer layer, WWorld world, Collection<LayerBlock> drafts) {
        this.layerService = layerService;
        this.layer = layer;
        this.world = world;
        for (LayerBlock draft : drafts) {
            Vector3Int position = draft.getBlock().getPosition();
            this.drafts
                    .computeIfAbsent(world.getChunkKey(position.getX(), position.getZ()), key -> new ArrayList<>())
                    .add(draft);
        }
    }

    /** The chunk can be changed, it is read again each time. */
    public Optional<LayerChunkData> load(String chunkKey) {
        Optional<LayerChunkData> stored =
                layerService.loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey);
        List<LayerBlock> drafted = drafts.get(chunkKey);
        if (drafted == null) {
            return stored;
        }
        String[] position = chunkKey.split(":");
        LayerChunkData chunk = stored.orElseGet(() -> LayerChunkData.builder()
                .cx(Integer.parseInt(position[0]))
                .cz(Integer.parseInt(position[1]))
                .blocks(new ArrayList<>())
                .build());
        Map<Vector3Int, LayerBlock> blocks = byPosition(chunk);
        for (LayerBlock block : drafted) {
            if (isAir(block)) {
                blocks.remove(block.getBlock().getPosition());
            } else {
                blocks.put(block.getBlock().getPosition(), block);
            }
        }
        chunk.setBlocks(new ArrayList<>(blocks.values()));
        return Optional.of(chunk);
    }

    /**
     * What has to be drafted, so that editors see other chunks.
     *
     * @param chunks the wanted content by chunk key
     * @return new and changed blocks, air for removed ones
     */
    public List<LayerBlock> findChanges(Map<String, LayerChunkData> chunks) {
        List<LayerBlock> changes = new ArrayList<>();
        chunks.forEach((key, chunk) -> {
            Map<Vector3Int, LayerBlock> before =
                    load(key).map(DraftedTerrain::byPosition).orElseGet(Map::of);
            Map<Vector3Int, LayerBlock> after = byPosition(chunk);
            after.forEach((position, block) -> {
                if (!block.equals(before.get(position))) {
                    changes.add(block);
                }
            });
            before.keySet().stream()
                    .filter(position -> !after.containsKey(position))
                    .map(ModelEditService::air)
                    .forEach(changes::add);
        });
        return changes;
    }

    public WWorld getWorld() {
        return world;
    }

    private static Map<Vector3Int, LayerBlock> byPosition(LayerChunkData chunk) {
        Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        for (LayerBlock block : chunk.getBlocks() == null ? List.<LayerBlock>of() : chunk.getBlocks()) {
            if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                blocks.put(block.getBlock().getPosition(), block);
            }
        }
        return blocks;
    }

    private static boolean isAir(LayerBlock block) {
        return StringUtils.isBlank(block.getBlock().getBlockTypeId())
                || BlockUtil.isAirType(block.getBlock().getBlockTypeId());
    }
}
