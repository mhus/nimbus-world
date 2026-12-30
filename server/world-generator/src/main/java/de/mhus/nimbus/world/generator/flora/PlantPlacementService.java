package de.mhus.nimbus.world.generator.flora;

import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderException;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.BlockGroupService;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Puts single plants at chosen places. They are not replaced when the biome of the hex is generated again. */
@Service
@RequiredArgsConstructor
public class PlantPlacementService {

    private static final int MAX_PLANTS = 200;

    private final PlantCatalogService catalogService;
    private final PlantBuilder plantBuilder;
    private final BlockGroupService groupService;
    private final GroundEditService groundService;
    private final WLayerService layerService;
    private final WWorldService worldService;

    /**
     * Either a plant of the catalog or a blueprint.
     *
     * @param flora      type of flora the plant is taken from, null for any
     * @param parameters of the blueprint, they replace those of the plant
     */
    public record Planting(
            int x, int z, String plant, String flora, String blueprint, Map<String, String> parameters) {}

    /** Draft the plants on the ground. If one of them can not grow at its place, nothing is drafted. */
    public BlockGroupService.GroupResult place(
            String worldId, Integer epoch, List<Planting> plantings, boolean preview) {
        if (plantings == null || plantings.isEmpty() || plantings.size() > MAX_PLANTS) {
            throw new IllegalArgumentException("Pass 1 to " + MAX_PLANTS + " plants");
        }
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        WLayer layer = groundService.requireGroundLayer(worldId, FloraGeneratorService.FLORA_LAYER_NAME, epoch);
        GroundHeights heights =
                new GroundHeights(layerService, world, groundService.requireGroundLayer(worldId, null, epoch));
        List<List<LayerBlock>> plants = new ArrayList<>();
        for (Planting planting : plantings) {
            plants.add(build(world, layer, planting, heights));
        }
        return groupService.add(worldId, layer.getName(), epoch, plants, preview);
    }

    private List<LayerBlock> build(WWorld world, WLayer layer, Planting planting, GroundHeights heights) {
        FloraPlantDefinition plant = resolve(world, planting);
        HeightDataDto height = heights.find(planting.x(), planting.z());
        String place = planting.x() + "," + planting.z();
        if (heights.findBlock(planting.x(), height.groundLevel(), planting.z()) == null) {
            throw new IllegalArgumentException("There is no ground at " + place);
        }
        FloraCategory category =
                FloraCategory.determine(height.groundLevel(), height.waterLevel(), world.getSeaLevel());
        int depth = height.waterLevel() - height.groundLevel();
        if (!plant.toConstraints().fitsPosition(depth, category)) {
            throw new IllegalArgumentException(plant.getName() + " can not grow at " + place + ": it is " + category
                    + (category == FloraCategory.LAND ? "" : ", " + depth + " deep") + ". See plants_list");
        }
        String group = PlantGroup.placed(
                HexMathUtil.flatToHex(
                        Vector2Int.builder().x(planting.x()).z(planting.z()).build(),
                        world.getPublicData().getHexGridSize()),
                plant.getName());
        try {
            return plantBuilder.build(world, layer, plant, planting.x(), planting.z(), heights, group);
        } catch (ModelBuilderException e) {
            throw new IllegalArgumentException(
                    plant.getName() + " can not be built at " + place + ": " + e.getMessage(), e);
        }
    }

    private FloraPlantDefinition resolve(WWorld world, Planting planting) {
        if (StringUtils.isBlank(planting.plant()) == StringUtils.isBlank(planting.blueprint())) {
            throw new IllegalArgumentException("Pass either a plant or a blueprint, see plants_list");
        }
        if (StringUtils.isNotBlank(planting.blueprint())) {
            return FloraPlantDefinition.builder()
                    .name(planting.blueprint())
                    .model(planting.blueprint())
                    .parameters(planting.parameters())
                    .land(true)
                    .water(true)
                    .sea(true)
                    .build();
        }
        FloraPlantDefinition plant =
                catalogService.requirePlant(world.getWorldId(), planting.plant(), planting.flora());
        if (planting.parameters() == null || planting.parameters().isEmpty()) {
            return plant;
        }
        Map<String, String> parameters =
                new HashMap<>(plant.getParameters() == null ? Map.of() : plant.getParameters());
        parameters.putAll(planting.parameters());
        return plant.toBuilder().parameters(parameters).build();
    }
}
