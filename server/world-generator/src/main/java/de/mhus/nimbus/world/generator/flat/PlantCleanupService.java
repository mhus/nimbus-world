package de.mhus.nimbus.world.generator.flat;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.flora.PlantCatalogService;
import de.mhus.nimbus.world.generator.flora.PlantGroup;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.TerrainCommitService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Removes generated plants from places where they can not grow. */
@Service
@RequiredArgsConstructor
public class PlantCleanupService {

    private static final String SOURCE = "plant-cleanup";

    private final WLayerService layerService;
    private final WWorldService worldService;
    private final GroundEditService groundService;
    private final FlatPlantService plantService;
    private final TerrainCommitService commitService;
    private final PlantCatalogService catalogService;

    /** Hex in axial coordinates. */
    public record Hex(int q, int r) {}

    /**
     * @param hex    only plants that were generated for this hex, null for the whole world
     * @param plants only plants with these names, all if it is empty
     */
    public record Selection(Hex hex, Set<String> plants) {}

    /**
     * @param plants   number of plants by name
     * @param hexes    number of hexes they are in
     * @param epoches  epochs that use the layer, the plants are removed from all of them
     * @param conflict why they can not be removed now, only for the preview
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CleanupResult(
            boolean preview,
            String layer,
            List<Integer> epoches,
            Map<String, Integer> plants,
            int hexes,
            int blocks,
            int chunks,
            String conflict) {}

    /** What was found in one layer. */
    private record Findings(Map<String, Integer> plants, Set<String> hexes, Map<String, Set<LayerBlock>> blocks) {}

    /**
     * Remove plants that stand on the surface of the water. Only floating plants belong there, other plants
     * of the water are placed on its bottom.
     */
    public List<CleanupResult> removeAfloat(String worldId, int epoch, Selection selection, boolean preview) {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        WLayer ground = groundService.requireGroundLayer(worldId, null, epoch);
        List<CleanupResult> results = new ArrayList<>();
        for (WLayer layer : plantService.findLayers(ground, epoch)) {
            // Searching takes long, so the layer is only locked to write
            Findings found = findAfloat(world, ground, layer, selection);
            if (found.blocks().isEmpty()) {
                continue;
            }
            if (preview) {
                var changes = commitService.preview(layer, remove(layer, found.blocks()));
                results.add(toResult(true, layer, found, changes.result(), changes.conflict()));
            } else {
                var written = commitService.commit(layer, SOURCE, () -> remove(layer, found.blocks()));
                results.add(toResult(false, layer, found, written, null));
            }
        }
        return results;
    }

    private static CleanupResult toResult(
            boolean preview, WLayer layer, Findings found, TerrainCommitService.CommitResult changes, String conflict) {
        return new CleanupResult(
                preview,
                layer.getName(),
                layer.getEpoches(),
                found.plants(),
                found.hexes().size(),
                changes.blocks(),
                changes.chunks(),
                conflict);
    }

    /** One hex after the other, the ground of the whole world does not fit into the memory. */
    private Findings findAfloat(WWorld world, WLayer ground, WLayer layer, Selection selection) {
        Findings found = new Findings(new TreeMap<>(), new HashSet<>(), new HashMap<>());
        Set<String> floating = catalogService.findFloating(world.getWorldId());
        loadPlants(layer, selection).forEach((hex, groups) -> {
            GroundSurface surface = new GroundSurface(layerService, world, ground);
            groups.forEach((group, blocks) -> {
                if (floating.contains(PlantGroup.plantOf(group))) {
                    return;
                }
                for (PlantShape plant : PlantShape.split(blocks, surface)) {
                    GroundSurface.Footing footing = surface.findFooting(plant.footColumn());
                    if (footing == null || !footing.isFlooded() || plant.footLevel() != footing.water() + 1) {
                        continue;
                    }
                    found.plants().merge(PlantGroup.plantOf(group), 1, Integer::sum);
                    found.hexes().add(hex);
                    plant.blocks()
                            .forEach(block -> found.blocks()
                                    .computeIfAbsent(chunkOf(world, block), key -> new HashSet<>())
                                    .add(block));
                }
            });
        });
        return found;
    }

    /** Blocks by hex and group. */
    private Map<String, Map<String, List<LayerBlock>>> loadPlants(WLayer layer, Selection selection) {
        String prefix = selection.hex() == null
                ? ""
                : PlantGroup.generatedPrefixOf(
                        selection.hex().q(), selection.hex().r());
        Map<String, Map<String, List<LayerBlock>>> plants = new HashMap<>();
        for (String key : layerService.findTerrainChunkKeys(layer.getWorldId(), layer.getLayerDataId())) {
            for (LayerBlock block : loadBlocks(layer, key)) {
                String group = block.getGroup();
                if (!PlantGroup.isGenerated(group)
                        || !group.startsWith(prefix)
                        || block.getBlock() == null
                        || block.getBlock().getPosition() == null
                        || !selection.plants().isEmpty() && !selection.plants().contains(PlantGroup.plantOf(group))) {
                    continue;
                }
                plants.computeIfAbsent(PlantGroup.hexOf(group), hex -> new HashMap<>())
                        .computeIfAbsent(group, name -> new ArrayList<>())
                        .add(block);
            }
        }
        return plants;
    }

    private Collection<LayerBlock> loadBlocks(WLayer layer, String chunkKey) {
        return layerService
                .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey)
                .map(LayerChunkData::getBlocks)
                .orElseGet(List::of);
    }

    /** The chunks as they are now without the blocks. Blocks that were changed since they were found stay. */
    private Map<String, LayerChunkData> remove(WLayer layer, Map<String, Set<LayerBlock>> blocks) {
        Map<String, LayerChunkData> chunks = new HashMap<>();
        blocks.forEach((key, removed) -> layerService
                .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), key)
                .ifPresent(chunk -> {
                    chunk.setBlocks(chunk.getBlocks().stream()
                            .filter(block -> !removed.contains(block))
                            .toList());
                    chunks.put(key, chunk);
                }));
        return chunks;
    }

    private static String chunkOf(WWorld world, LayerBlock block) {
        var position = block.getBlock().getPosition();
        return TypeUtil.toStringChunkCoord(world.getChunkX(position.getX()), world.getChunkZ(position.getZ()));
    }
}
