package de.mhus.nimbus.world.generator.flora;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.modelbuilder.ConditionEvaluator;
import de.mhus.nimbus.world.generator.modelbuilder.FloraConstraints;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderException;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.TerrainCommitService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.stereotype.Service;

/**
 * Service for generating flora on a single hex grid.
 * Reads flora configuration from WHexGrid parameters (set by the composer/biome),
 * loads flora type definitions from WAnything, and builds plants using ModelBuilderService.
 * Supports three flora categories: LAND, WATER (freshwater), and SEA (marine).
 * Plants are selected by weight and can optionally be clustered.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FloraGeneratorService {

    private static final String SOURCE = "flora-generator";
    public static final String FLORA_LAYER_NAME = "flora";
    private static final String GROUND_LAYER_NAME = "ground";
    private static final double DENSITY_DIVIDER = 10.0; // reduce density by this factor to avoid overpopulation

    private final WWorldService worldService;
    private final WHexGridService hexGridService;
    private final PlantCatalogService catalogService;
    private final WLayerService layerService;
    private final PlantBuilder plantBuilder;
    private final TerrainCommitService commitService;

    /**
     * @param flora    type of the flora from the parameters of the hex, null if there is none
     * @param plants   number of new plants by name
     * @param placed   blocks of the new plants
     * @param blocks   changed blocks, with those of the plants that were there before
     * @param conflict why it can not be written now, only for the preview
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FloraResult(
            boolean preview,
            String layer,
            String flora,
            Map<String, Integer> plants,
            int placed,
            int blocks,
            int chunks,
            String conflict) {}

    /**
     * What differs from the parameters of the hex.
     *
     * @param epoch   epoch whose layers are used, null for the original layers
     * @param flora   type of the flora instead of gf_flora
     * @param density density instead of gf_density, 0 removes the generated plants
     */
    public record Variation(Integer epoch, String flora, Double density) {

        public static final Variation NONE = new Variation(null, null, null);
    }

    /** New plants of a hex by chunk key. */
    private record Growth(Map<String, List<LayerBlock>> chunks, Map<String, Integer> plants) {

        void add(WWorld world, String plant, List<LayerBlock> blocks) {
            plants.merge(plant, 1, Integer::sum);
            for (LayerBlock block : blocks) {
                Vector3Int position = block.getBlock().getPosition();
                chunks.computeIfAbsent(world.getChunkKey(position.getX(), position.getZ()), key -> new ArrayList<>())
                        .add(block);
            }
        }

        int countBlocks() {
            return chunks.values().stream().mapToInt(List::size).sum();
        }
    }

    /**
     * Replace the generated plants of a hex by new ones. All others stay: those of the neighbors and those that were
     * placed on purpose. Can be undone like other commits of a layer.
     */
    public FloraResult generateFlora(String worldId, int hexQ, int hexR, Variation variation, boolean preview)
            throws ModelBuilderException {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new ModelBuilderException("World not found: " + worldId));
        WHexGrid hexGrid = findHex(worldId, HexVector2.builder().q(hexQ).r(hexR).build(), variation.epoch())
                .orElseThrow(() -> new ModelBuilderException("HexGrid not found: " + hexQ + ";" + hexR));
        WLayer floraLayer = findLayer(worldId, FLORA_LAYER_NAME, variation.epoch())
                .orElseThrow(() -> new ModelBuilderException("Flora layer not found for world: " + worldId));

        String floraType =
                Strings.isBlank(variation.flora()) ? hexGrid.getParameters().get("gf_flora") : variation.flora();
        FloraTypeDefinition floraDef = Strings.isBlank(floraType)
                ? null
                : catalogService.findFlora(worldId, floraType).orElse(null);
        if (floraDef == null
                || floraDef.getPlants() == null
                || floraDef.getPlants().isEmpty()) {
            log.info("Flora type '{}' has no plants for hex {},{}", floraType, hexQ, hexR);
            return new FloraResult(preview, floraLayer.getName(), null, Map.of(), 0, 0, 0, null);
        }

        Growth growth = grow(world, hexGrid, floraLayer, floraDef, variation, hexQ, hexR);
        String prefix = PlantGroup.generatedPrefixOf(hexQ, hexR);
        TerrainCommitService.CommitPreview changes = preview
                ? commitService.preview(floraLayer, replacePlants(world, hexGrid, floraLayer, prefix, growth))
                : new TerrainCommitService.CommitPreview(
                        commitService.commit(
                                floraLayer, SOURCE, () -> replacePlants(world, hexGrid, floraLayer, prefix, growth)),
                        null);
        log.info(
                "Generated flora for hex {},{}: {} blocks in {} chunks",
                hexQ,
                hexR,
                growth.countBlocks(),
                growth.chunks().size());
        return new FloraResult(
                preview,
                floraLayer.getName(),
                floraType,
                growth.plants(),
                growth.countBlocks(),
                changes.result().blocks(),
                changes.result().chunks(),
                changes.conflict());
    }

    private Optional<WHexGrid> findHex(String worldId, HexVector2 position, Integer epoch) {
        return epoch == null
                ? hexGridService.findByWorldIdAndPosition(worldId, position)
                : Optional.ofNullable(hexGridService
                        .findByWorldIdAndPositions(worldId, List.of(position), epoch)
                        .get(TypeUtil.toStringHexCoord(position)));
    }

    private Optional<WLayer> findLayer(String worldId, String name, Integer epoch) {
        return epoch == null
                ? layerService.findByWorldIdAndName(worldId, name)
                : layerService.findByWorldIdAndName(worldId, name, epoch);
    }

    private Growth grow(
            WWorld world,
            WHexGrid hexGrid,
            WLayer floraLayer,
            FloraTypeDefinition floraDef,
            Variation variation,
            int hexQ,
            int hexR) {
        double density = (variation.density() == null
                        ? parseDouble(hexGrid.getParameters().get("gf_density"), 0.2)
                        : variation.density())
                / DENSITY_DIVIDER;
        // Hex grid context parameters (g_* without prefix) for conditions and model building
        Map<String, String> hexContext = extractHexContext(hexGrid.getParameters());
        WLayer groundLayer = findLayer(world.getWorldId(), GROUND_LAYER_NAME, variation.epoch())
                .orElse(null);
        Integer seaLevel = world.getSeaLevel();
        Random random = new Random();
        GroundHeights heights = new GroundHeights(layerService, world, groundLayer);
        Growth growth = new Growth(new HashMap<>(), new TreeMap<>());
        PlantSpacing spacing = new PlantSpacing();
        int floraIndex = 0;

        for (Vector2Int flatPos : hexGrid.getFlatPositionSet(world)) {
            if (random.nextDouble() >= density) continue;

            HeightDataDto heightInfo = heights.find(flatPos.getX(), flatPos.getZ());
            FloraCategory category =
                    FloraCategory.determine(heightInfo.groundLevel(), heightInfo.waterLevel(), seaLevel);
            int waterDepth = heightInfo.waterLevel() - heightInfo.groundLevel();

            Map<String, Object> conditionVars = buildFloraConditionContext(
                    heightInfo, category, waterDepth, flatPos.getX(), flatPos.getZ(), seaLevel, random, hexContext);

            FloraPlantDefinition plant =
                    selectPlant(floraDef, waterDepth, category, random, conditionVars, spacing, flatPos);
            if (plant == null) continue;

            // Enrich plant parameters with hex grid context for model building
            if (!hexContext.isEmpty()) {
                Map<String, String> mergedParams = new HashMap<>(hexContext);
                if (plant.getParameters() != null) mergedParams.putAll(plant.getParameters());
                plant = plant.toBuilder().parameters(mergedParams).build();
            }

            LayerBlock groundBlock = heights.findBlock(flatPos.getX(), heightInfo.groundLevel(), flatPos.getZ());
            if (groundBlock == null) continue;
            if (!fitsGround(plant, groundBlock, category)) continue;

            String group = PlantGroup.generated(hexQ, hexR, plant.getName(), floraIndex);
            floraIndex++;
            growCluster(world, floraLayer, plant, flatPos, category, heights, seaLevel, random, group, spacing, growth);
        }
        return growth;
    }

    /** The chunks as they are now with the new plants. What stays there keeps its place if a new plant meets it. */
    private Map<String, LayerChunkData> replacePlants(
            WWorld world, WHexGrid hexGrid, WLayer layer, String prefix, Growth growth) {
        Set<String> keys = new HashSet<>(growth.chunks().keySet());
        for (String key : hexGrid.getAffectedChunkKeys(world)) {
            String[] position = key.split(":");
            // Crowns reach into the chunks around
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    keys.add(TypeUtil.toStringChunkCoord(
                            Integer.parseInt(position[0]) + x, Integer.parseInt(position[1]) + z));
                }
            }
        }
        Map<String, LayerChunkData> chunks = new HashMap<>();
        for (String key : keys) {
            List<LayerBlock> added = growth.chunks().getOrDefault(key, List.of());
            Optional<LayerChunkData> stored =
                    layerService.loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), key);
            if (stored.isEmpty() && added.isEmpty()) {
                continue;
            }
            String[] position = key.split(":");
            LayerChunkData chunk = stored.orElseGet(() -> LayerChunkData.builder()
                    .cx(Integer.parseInt(position[0]))
                    .cz(Integer.parseInt(position[1]))
                    .build());
            List<LayerBlock> blocks = new ArrayList<>(chunk.getBlocks().stream()
                    .filter(block ->
                            block.getGroup() == null || !block.getGroup().startsWith(prefix))
                    .toList());
            Set<Vector3Int> occupied = blocks.stream()
                    .map(block -> block.getBlock().getPosition())
                    .collect(Collectors.toCollection(HashSet::new));
            added.stream()
                    .filter(block -> occupied.add(block.getBlock().getPosition()))
                    .forEach(blocks::add);
            chunk.setBlocks(blocks);
            chunks.put(key, chunk);
        }
        return chunks;
    }

    /**
     * Select a plant from the flora type definition that fits the position constraints
     * and the distance to the plants around, and whose optional when-condition evaluates to true.
     * Uses weight-based random selection among all fitting candidates.
     */
    private FloraPlantDefinition selectPlant(
            FloraTypeDefinition floraDef,
            int waterDepth,
            FloraCategory category,
            Random random,
            Map<String, Object> conditionVars,
            PlantSpacing spacing,
            Vector2Int place) {
        List<FloraPlantDefinition> candidates = new ArrayList<>();
        double totalWeight = 0;

        for (FloraPlantDefinition plant : floraDef.getPlants()) {
            FloraConstraints constraints = plant.toConstraints();
            if (!constraints.fitsPosition(waterDepth, category)) continue;
            if (!spacing.hasRoom(plant, place.getX(), place.getZ())) continue;
            if (Strings.isNotBlank(plant.getWhen())) {
                if (!ConditionEvaluator.evaluate(plant.getWhen(), conditionVars)) continue;
            }
            candidates.add(plant);
            totalWeight += plant.getWeight();
        }

        if (candidates.isEmpty()) return null;

        double roll = random.nextDouble() * totalWeight;
        double cumulative = 0;
        for (FloraPlantDefinition candidate : candidates) {
            cumulative += candidate.getWeight();
            if (roll < cumulative) return candidate;
        }
        return candidates.getLast();
    }

    private Map<String, Object> buildFloraConditionContext(
            HeightDataDto heightInfo,
            FloraCategory category,
            int waterDepth,
            int worldX,
            int worldZ,
            Integer seaLevel,
            Random random,
            Map<String, String> hexContext) {
        Map<String, Object> vars = new HashMap<>();
        // Hex grid context parameters (e.g. builder, flora, density)
        vars.putAll(hexContext);
        vars.put("groundLevel", heightInfo.groundLevel());
        vars.put("waterLevel", heightInfo.waterLevel());
        vars.put("waterDepth", waterDepth);
        vars.put("category", category.name());
        vars.put("worldX", worldX);
        vars.put("worldZ", worldZ);
        if (seaLevel != null) vars.put("seaLevel", seaLevel);
        vars.put("random", random.nextDouble());
        return vars;
    }

    /**
     * Extract hex grid parameters as context map.
     * Strips known prefixes: g_ and gf_ (e.g. g_builder -> builder, gf_density -> density).
     */
    private static Map<String, String> extractHexContext(Map<String, String> params) {
        Map<String, String> context = new HashMap<>();
        if (params == null) return context;
        for (var entry : params.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (value == null) continue;
            if (key.startsWith("gf_")) {
                context.put(key.substring(3), value);
            } else if (key.startsWith("g_")) {
                context.put(key.substring(2), value);
            }
        }
        return context;
    }

    /** Build a plant and, if it grows in clusters, others of its kind around it. */
    private void growCluster(
            WWorld world,
            WLayer floraLayer,
            FloraPlantDefinition plant,
            Vector2Int center,
            FloraCategory category,
            GroundHeights heights,
            Integer seaLevel,
            Random random,
            String group,
            PlantSpacing spacing,
            Growth growth) {
        growPlant(world, floraLayer, plant, center.getX(), center.getZ(), heights, group, growth);
        spacing.add(plant, center.getX(), center.getZ());
        int count = plant.getClusterCount() == null ? 1 : plant.getClusterCount();
        int spread = plant.getClusterSpread();
        for (int i = 1; i < count; i++) {
            int x = center.getX() + random.nextInt(spread * 2 + 1) - spread;
            int z = center.getZ() + random.nextInt(spread * 2 + 1) - spread;
            HeightDataDto height = heights.find(x, z);
            FloraCategory clusterCategory =
                    FloraCategory.determine(height.groundLevel(), height.waterLevel(), seaLevel);
            if (clusterCategory != category
                    || !plant.toConstraints()
                            .fitsPosition(height.waterLevel() - height.groundLevel(), clusterCategory)) {
                continue;
            }
            LayerBlock ground = heights.findBlock(x, height.groundLevel(), z);
            if (ground != null && fitsGround(plant, ground, clusterCategory) && spacing.hasRoom(plant, x, z)) {
                growPlant(world, floraLayer, plant, x, z, heights, group, growth);
                spacing.add(plant, x, z);
            }
        }
    }

    private void growPlant(
            WWorld world,
            WLayer floraLayer,
            FloraPlantDefinition plant,
            int x,
            int z,
            GroundHeights heights,
            String group,
            Growth growth) {
        try {
            growth.add(world, plant.getName(), plantBuilder.build(world, floraLayer, plant, x, z, heights, group));
        } catch (Exception e) {
            // One broken blueprint does not prevent the others
            log.warn("Failed to build flora '{}' at {},{}", plant.getName(), x, z, e);
        }
    }

    private boolean fitsGround(FloraPlantDefinition plant, LayerBlock groundBlock, FloraCategory category) {
        // 1. Group check
        String groundGroup = groundBlock.getGroup();
        String prefix = plant.getGroundGroupPrefix();
        if (category == FloraCategory.LAND) {
            if (Strings.isNotBlank(prefix)) {
                if (Strings.isBlank(groundGroup) || !groundGroup.startsWith(prefix)) return false;
            } else {
                if (Strings.isNotBlank(groundGroup)) return false;
            }
        } else {
            // WATER/SEA: only check when prefix is defined
            if (Strings.isNotBlank(prefix)) {
                if (Strings.isBlank(groundGroup) || !groundGroup.startsWith(prefix)) return false;
            }
        }

        // 2. onlyGround check
        String blockType = groundBlock.getBlock().getBlockTypeId();
        if (Strings.isNotBlank(plant.getOnlyGround())) {
            Set<String> allowed = Set.of(plant.getOnlyGround().split(","));
            if (!allowed.contains(blockType)) return false;
        }

        // 3. excludedGround check
        if (Strings.isNotBlank(plant.getExcludedGround())) {
            Set<String> excluded = Set.of(plant.getExcludedGround().split(","));
            if (excluded.contains(blockType)) return false;
        }

        return true;
    }

    private static double parseDouble(String value, double defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
