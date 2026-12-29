package de.mhus.nimbus.world.generator.composer.town;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerModel;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.stereotype.Service;

/**
 * Service for loading structure/building definitions from the region collection.
 *
 * Structures are stored as WLayerModel entities in a 'structures' WLayer
 * within the region collection. Each model has 'kind' and 'style' metadata
 * in its parameters map.
 *
 * The service loads model summaries (without block content) and builds
 * a StructuresIndex for fast lookup by style and kind.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StructuresGeneratorService {

    private static final String STRUCTURES_LAYER_NAME = "structures";

    private final WLayerService layerService;

    /**
     * Finds and indexes all structures available for the given worldId.
     *
     * Resolves the region collection from the worldId, looks up the 'structures' layer,
     * and loads all WLayerModel summaries. Each model's 'kind' and 'style' parameters
     * are used to build a StructuresIndex.
     *
     * @param worldId World ID (regular or collection)
     * @return StructuresIndex populated with available building definitions
     */
    public StructuresIndex findStructuresForWorldId(String worldId) {
        StructuresIndex index = new StructuresIndex();

        WorldId wid = WorldId.of(worldId).orElse(null);
        if (wid == null) {
            log.warn("Invalid worldId: {}", worldId);
            return index;
        }

        // Resolve region collection worldId
        WorldId regionWorldId = wid.toRegionCollection();
        String regionId = regionWorldId.getId();

        log.debug("Loading structures for worldId={} from region collection={}", worldId, regionId);

        // Find the 'structures' layer in the region collection
        var layerOpt = layerService.findByWorldIdAndName(regionId, STRUCTURES_LAYER_NAME);
        if (layerOpt.isEmpty()) {
            log.info(
                    "No '{}' layer found in region collection {} for worldId={}",
                    STRUCTURES_LAYER_NAME,
                    regionId,
                    worldId);
            return index;
        }

        WLayer layer = layerOpt.get();
        String layerDataId = layer.getLayerDataId();

        // Load model summaries (metadata only, no block content)
        List<WLayerModel> modelSummaries = layerService.listModelSummaries(layerDataId);

        log.debug("Found {} model summaries in structures layer (layerDataId={})", modelSummaries.size(), layerDataId);

        int loaded = 0;
        int skipped = 0;

        for (WLayerModel model : modelSummaries) {
            String kind = model.getParameters() != null ? model.getParameters().get("kind") : null;
            String style = model.getParameters() != null ? model.getParameters().get("style") : null;

            if (Strings.isBlank(kind) || Strings.isBlank(style)) {
                log.debug(
                        "Skipping model '{}' - missing kind or style (kind={}, style={})",
                        model.getName(),
                        kind,
                        style);
                skipped++;
                continue;
            }

            BuildingDefinition building = BuildingDefinition.builder()
                    .buildingId(model.getName())
                    .title(model.getTitle() != null ? model.getTitle() : model.getName())
                    .style(style)
                    .kind(kind)
                    .dimensions(de.mhus.nimbus.generated.types.Vector3Int.builder()
                            .x(model.getSizeX())
                            .y(model.getSizeY())
                            .z(model.getSizeZ())
                            .build())
                    .build();

            index.addBuilding(building);
            loaded++;
        }

        log.info(
                "StructuresIndex for worldId={}: loaded {} buildings, skipped {} (total models: {})",
                worldId,
                loaded,
                skipped,
                modelSummaries.size());

        return index;
    }

    /**
     * Name of the model for a building of a village.
     *
     * @param position position of the hex grid, e.g. '2;-3'
     * @param hexQ     place of the building in the village
     * @param hexR     place of the building in the village
     */
    public static String structureModelName(String buildingId, String position, int hexQ, int hexR) {
        return buildingId + "-" + position + "-" + hexQ + "_" + hexR;
    }

    /**
     * Finds the buildings that the generator placed for a hex grid. Models placed by
     * somebody else in the same area have other names and are not part of the result.
     *
     * @param coordinate Hex axial coordinate (q, r) identifying the hex grid cell
     * @param layer      The world's 'structures' layer (MODEL type)
     * @return summaries of the models
     */
    public List<WLayerModel> findGeneratedStructures(HexVector2 coordinate, WLayer layer) {
        Pattern name = Pattern.compile(
                ".+-" + Pattern.quote(coordinate.getQ() + ";" + coordinate.getR()) + "-(-?\\d+)_(-?\\d+)");
        return layerService.listModelSummaries(layer.getLayerDataId()).stream()
                .filter(model ->
                        model.getName() != null && name.matcher(model.getName()).matches())
                .toList();
    }

    /**
     * Whether the generator placed buildings for a hex grid.
     *
     * @param worldId    World ID
     * @param coordinate Hex axial coordinate (q, r) identifying the hex grid cell
     */
    public boolean hasGeneratedStructures(String worldId, HexVector2 coordinate) {
        return layerService
                .findByWorldIdAndName(worldId, STRUCTURES_LAYER_NAME)
                .map(layer -> !findGeneratedStructures(coordinate, layer).isEmpty())
                .orElse(false);
    }

    /**
     * Removes the buildings that the generator placed for a hex grid. Models placed by
     * somebody else are kept.
     *
     * @param coordinate Hex axial coordinate (q, r) identifying the hex grid cell
     * @param layer      The world's 'structures' layer (MODEL type)
     * @return Number of deleted models
     */
    public int clearGeneratedStructures(HexVector2 coordinate, WLayer layer) {
        List<WLayerModel> models = findGeneratedStructures(coordinate, layer);
        for (WLayerModel model : models) {
            layerService.deleteModelById(model.getId());
            log.debug("Deleted structure model '{}' from hex {}", model.getName(), coordinate);
        }
        log.info(
                "Cleared {} structure models in hex ({},{}) for layer {}",
                models.size(),
                coordinate.getQ(),
                coordinate.getR(),
                layer.getName());
        return models.size();
    }

    /**
     * Syncs all models in the given layer to WLayerTerrain chunks.
     * Uses {@link WLayerService#recreateModelBasedLayer} to project model blocks
     * into terrain storage without triggering dirty chunk markers.
     *
     * @param world      The world
     * @param layer      The structures layer (MODEL type)
     * @param coordinate Hex coordinate (for logging context)
     */
    public void syncLayerModelsToTerrain(WWorld world, WLayer layer, HexVector2 coordinate) {
        String worldId = world.getWorldId();
        String layerDataId = layer.getLayerDataId();

        log.info(
                "Syncing structure models to terrain for hex ({},{}) in layer {}",
                coordinate.getQ(),
                coordinate.getR(),
                layer.getName());

        int chunks = layerService.recreateModelBasedLayer(worldId, layerDataId, false);

        log.info(
                "Synced structure models to terrain: {} chunks recreated for layer {} in hex ({},{})",
                chunks,
                layer.getName(),
                coordinate.getQ(),
                coordinate.getR());
    }
}
