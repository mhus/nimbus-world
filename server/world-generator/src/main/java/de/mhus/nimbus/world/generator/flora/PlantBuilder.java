package de.mhus.nimbus.world.generator.flora;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderContext;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderException;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderService;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Builds single plants from their definition, either a stack of blocks or a blueprint. */
@Service
@RequiredArgsConstructor
public class PlantBuilder {

    public static final String BLUEPRINTS = "flora-models";

    private static final String STACKED_MODEL = "stacked";

    private final ModelBuilderService modelBuilderService;

    /**
     * Build a plant on the ground, or on the water if it is floating. Nothing is written. If a part of the plant covers another one, the first one counts,
     * e.g. the trunk and not the leaves. On a slope the ground stays as it is, only roots replace it.
     */
    public List<LayerBlock> build(
            WWorld world, WLayer layer, FloraPlantDefinition plant, int x, int z, GroundHeights heights, String group)
            throws ModelBuilderException {
        HeightDataDto height = heights.find(x, z);
        Vector3Int start =
                Vector3Int.builder().x(x).y(footLevel(plant, height)).z(z).build();
        ModelBuilderContext context = isStack(plant)
                ? buildStack(world, layer, plant.getBlocks(), start, group)
                : modelBuilderService.buildModel(
                        world,
                        layer,
                        BLUEPRINTS,
                        plant.getModel(),
                        start,
                        toParameters(plant, height),
                        group,
                        position -> isGround(heights, position));
        Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        context.getChunkDataMap()
                .values()
                .forEach(chunk -> chunk.getBlocks()
                        .forEach(block -> blocks.putIfAbsent(block.getBlock().getPosition(), block)));
        blocks.keySet().removeIf(position -> position.getY() >= start.getY() && isGround(heights, position));
        List<LayerBlock> built = List.copyOf(blocks.values());
        if (plant.getCollect() != null) {
            plant.getCollect().applyTo(built);
        }
        return built;
    }

    private static int footLevel(FloraPlantDefinition plant, HeightDataDto height) {
        return 1 + (plant.isFloating() ? Math.max(height.groundLevel(), height.waterLevel()) : height.groundLevel());
    }

    private static boolean isGround(GroundHeights heights, Vector3Int position) {
        LayerBlock block = heights.findBlock(position.getX(), position.getY(), position.getZ());
        return block != null && !GroundHeights.isWater(block.getBlock().getBlockTypeId());
    }

    private static boolean isStack(FloraPlantDefinition plant) {
        return STACKED_MODEL.equals(plant.getModel())
                || plant.getModel() == null
                        && plant.getBlocks() != null
                        && !plant.getBlocks().isEmpty();
    }

    private static Map<String, String> toParameters(FloraPlantDefinition plant, HeightDataDto height) {
        Map<String, String> parameters = new HashMap<>();
        if (plant.getParameters() != null) {
            parameters.putAll(plant.getParameters());
        }
        if (height.waterLevel() > height.groundLevel()) {
            parameters.put("waterLevel", String.valueOf(height.waterLevel()));
            parameters.put("waterDepth", String.valueOf(height.waterLevel() - height.groundLevel()));
        }
        return parameters;
    }

    private static ModelBuilderContext buildStack(
            WWorld world, WLayer layer, List<String> blockTypes, Vector3Int start, String group)
            throws ModelBuilderException {
        if (blockTypes == null || blockTypes.isEmpty()) {
            throw new ModelBuilderException("Block stack has no block types");
        }
        ModelBuilderContext context = ModelBuilderContext.builder()
                .world(world)
                .layer(layer)
                .position(start)
                .random(new Random())
                .group(group)
                .fillBlockLevel(true)
                .startY(start.getY())
                .build();
        for (String blockType : blockTypes) {
            context.setBlockType(blockType);
            context.paintAtCursor();
            context.incrementY();
        }
        return context;
    }
}
