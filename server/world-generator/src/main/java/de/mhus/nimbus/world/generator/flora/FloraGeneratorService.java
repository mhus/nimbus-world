package de.mhus.nimbus.world.generator.flora;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.modelbuilder.ConditionEvaluator;
import de.mhus.nimbus.world.generator.modelbuilder.FloraConstraints;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderContext;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderException;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderService;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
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

    /** Blocks that belong together have the same group, it starts with this. */
    public static final String GROUP_PREFIX = "gf_";

    private static final String FLORA_COLLECTION = "flora";
    private static final String FLORA_MODELS_COLLECTION = "flora-models";
    private static final String FLORA_LAYER_NAME = "flora";
    private static final String GROUND_LAYER_NAME = "ground";
    private static final String STACKED_MODEL = "stacked";
    private static final double DENSITY_DIVIDER = 10.0; // reduce density by this factor to avoid overpopulation

    private final WWorldService worldService;
    private final WHexGridService hexGridService;
    private final WAnythingService anythingService;
    private final WLayerService layerService;
    private final ModelBuilderService modelBuilderService;

    private static String toHex(int value) {
        return Integer.toHexString(value);
    }

    /**
     * Generate flora for a single hex grid.
     *
     * @param worldId the world identifier
     * @param hexQ    hex axial coordinate Q
     * @param hexR    hex axial coordinate R
     * @return number of blocks placed
     */
    public int generateFlora(String worldId, int hexQ, int hexR) throws ModelBuilderException {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new ModelBuilderException("World not found: " + worldId));

        String position = hexQ + ";" + hexR;
        HexVector2 hexPos = HexVector2.builder().q(hexQ).r(hexR).build();
        WHexGrid hexGrid = hexGridService
                .findByWorldIdAndPosition(worldId, hexPos)
                .orElseThrow(() -> new ModelBuilderException("HexGrid not found: " + position));

        Map<String, String> params = hexGrid.getParameters();
        String floraType = params.get("gf_flora");
        double density = parseDouble(params.get("gf_density"), 0.2) / DENSITY_DIVIDER;

        if (floraType == null || floraType.isBlank()) {
            log.info("No flora configured for hex {},{}", hexQ, hexR);
            return 0;
        }

        // Extract hex grid context parameters (g_* without prefix) for conditions and model building
        Map<String, String> hexContext = extractHexContext(params);

        WorldId regionWorldId = WorldId.of(worldId).orElseThrow().toRegionCollection();

        FloraTypeDefinition floraDef = loadFloraTypeDefinition(regionWorldId.getId(), floraType);
        if (floraDef == null
                || floraDef.getPlants() == null
                || floraDef.getPlants().isEmpty()) {
            log.info("Flora type '{}' has no plants for hex {},{}", floraType, hexQ, hexR);
            return 0;
        }

        WLayer floraLayer = layerService
                .findByWorldIdAndName(worldId, FLORA_LAYER_NAME)
                .orElseThrow(() -> new ModelBuilderException("Flora layer not found for world: " + worldId));

        WLayer groundLayer =
                layerService.findByWorldIdAndName(worldId, GROUND_LAYER_NAME).orElse(null);

        // Clear existing flora in this hex grid before generating new flora
        layerService.clearTerrainInHexGrid(worldId, floraLayer, hexGrid);

        int chunkSize = world.getPublicData().getChunkSize();
        int defaultGroundLevel = world.getGroundLevel();
        Integer seaLevel = world.getSeaLevel();
        Random random = new Random();
        Map<String, LayerChunkData> allChunkData = new HashMap<>();
        Map<String, LayerChunkData> groundChunkCache = new HashMap<>();
        int totalBlockCount = 0;
        int floraIndex = 0;

        for (Vector2Int flatPos : hexGrid.getFlatPositionSet(world)) {

            HeightDataDto heightInfo = getHeightDataDto(
                    worldId,
                    groundLayer,
                    flatPos.getX(),
                    flatPos.getZ(),
                    chunkSize,
                    defaultGroundLevel,
                    groundChunkCache);

            FloraCategory category =
                    FloraCategory.determine(heightInfo.groundLevel(), heightInfo.waterLevel(), seaLevel);

            if (random.nextDouble() >= density) continue;

            int waterDepth = heightInfo.waterLevel() - heightInfo.groundLevel();

            Map<String, Object> conditionVars = buildFloraConditionContext(
                    heightInfo, category, waterDepth, flatPos.getX(), flatPos.getZ(), seaLevel, random, hexContext);

            FloraPlantDefinition plant = selectPlant(floraDef, waterDepth, category, random, conditionVars);
            if (plant == null) continue;

            // Enrich plant parameters with hex grid context for model building
            if (!hexContext.isEmpty()) {
                Map<String, String> mergedParams = new HashMap<>(hexContext);
                if (plant.getParameters() != null) mergedParams.putAll(plant.getParameters());
                plant = plant.toBuilder().parameters(mergedParams).build();
            }

            // Ground block check
            LayerBlock groundBlock = findGroundBlock(
                    worldId,
                    groundLayer,
                    flatPos.getX(),
                    heightInfo.groundLevel(),
                    flatPos.getZ(),
                    chunkSize,
                    groundChunkCache);
            if (groundBlock == null) continue;
            if (!fitsGround(plant, groundBlock, category)) continue;

            String group = GROUP_PREFIX + toHex(hexQ) + "_" + toHex(hexR) + "_" + plant.getName() + "_" + floraIndex;
            floraIndex++;

            Vector3Int startPos = Vector3Int.builder()
                    .x(flatPos.getX())
                    .y(heightInfo.groundLevel() + 1)
                    .z(flatPos.getZ())
                    .build();

            totalBlockCount += buildPlantWithClustering(
                    world,
                    floraLayer,
                    plant,
                    startPos,
                    waterDepth,
                    category,
                    heightInfo,
                    worldId,
                    groundLayer,
                    chunkSize,
                    defaultGroundLevel,
                    groundChunkCache,
                    seaLevel,
                    random,
                    allChunkData,
                    group);
        }

        for (Map.Entry<String, LayerChunkData> entry : allChunkData.entrySet()) {
            layerService.saveTerrainChunkSilent(worldId, floraLayer.getLayerDataId(), entry.getKey(), entry.getValue());
        }

        // Mark all hex grid chunks as dirty (covers both cleared and newly generated chunks)
        layerService.markHexGridDirty(worldId, hexGrid);

        log.info(
                "Generated flora for hex {},{}: {} blocks in {} chunks",
                hexQ,
                hexR,
                totalBlockCount,
                allChunkData.size());
        return totalBlockCount;
    }

    private FloraTypeDefinition loadFloraTypeDefinition(String regionWorldId, String floraType) {
        WAnything entry = anythingService
                .findByWorldIdAndCollectionAndName(regionWorldId, FLORA_COLLECTION, floraType)
                .orElse(null);
        if (entry == null) {
            log.warn("Flora type definition not found: {}", floraType);
            return null;
        }
        return entry.getDataAs(FloraTypeDefinition.class).orElse(null);
    }

    /**
     * Select a plant from the flora type definition that fits the position constraints
     * and whose optional when-condition evaluates to true.
     * Uses weight-based random selection among all fitting candidates.
     */
    private FloraPlantDefinition selectPlant(
            FloraTypeDefinition floraDef,
            int waterDepth,
            FloraCategory category,
            Random random,
            Map<String, Object> conditionVars) {
        List<FloraPlantDefinition> candidates = new ArrayList<>();
        double totalWeight = 0;

        for (FloraPlantDefinition plant : floraDef.getPlants()) {
            FloraConstraints constraints = plant.toConstraints();
            if (!constraints.fitsPosition(waterDepth, category)) continue;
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

    /**
     * Build a plant at the given position, optionally with clustering.
     * Returns total block count placed.
     */
    private int buildPlantWithClustering(
            WWorld world,
            WLayer floraLayer,
            FloraPlantDefinition plant,
            Vector3Int startPos,
            int waterDepth,
            FloraCategory category,
            HeightDataDto heightInfo,
            String worldId,
            WLayer groundLayer,
            int chunkSize,
            int defaultGroundLevel,
            Map<String, LayerChunkData> groundChunkCache,
            Integer seaLevel,
            Random random,
            Map<String, LayerChunkData> allChunkData,
            String group) {
        int totalBlocks = 0;

        // Build the first plant at original position
        totalBlocks += buildSinglePlant(world, floraLayer, plant, startPos, waterDepth, category, allChunkData, group);

        // Build cluster copies if configured
        if (plant.getClusterCount() != null && plant.getClusterCount() > 1) {
            int spread = plant.getClusterSpread();
            for (int i = 1; i < plant.getClusterCount(); i++) {
                int offsetX = random.nextInt(spread * 2 + 1) - spread;
                int offsetZ = random.nextInt(spread * 2 + 1) - spread;
                int clusterX = startPos.getX() + offsetX;
                int clusterZ = startPos.getZ() + offsetZ;

                HeightDataDto clusterHeight = getHeightDataDto(
                        worldId, groundLayer, clusterX, clusterZ, chunkSize, defaultGroundLevel, groundChunkCache);

                FloraCategory clusterCategory =
                        FloraCategory.determine(clusterHeight.groundLevel(), clusterHeight.waterLevel(), seaLevel);
                if (clusterCategory != category) continue;

                int clusterWaterDepth = clusterHeight.waterLevel() - clusterHeight.groundLevel();
                FloraConstraints constraints = plant.toConstraints();
                if (!constraints.fitsPosition(clusterWaterDepth, clusterCategory)) continue;

                // Ground block check for cluster position
                LayerBlock clusterGroundBlock = findGroundBlock(
                        worldId,
                        groundLayer,
                        clusterX,
                        clusterHeight.groundLevel(),
                        clusterZ,
                        chunkSize,
                        groundChunkCache);
                if (clusterGroundBlock == null) continue;
                if (!fitsGround(plant, clusterGroundBlock, clusterCategory)) continue;

                Vector3Int clusterPos = Vector3Int.builder()
                        .x(clusterX)
                        .y(clusterHeight.groundLevel() + 1)
                        .z(clusterZ)
                        .build();

                totalBlocks += buildSinglePlant(
                        world, floraLayer, plant, clusterPos, clusterWaterDepth, clusterCategory, allChunkData, group);
            }
        }

        return totalBlocks;
    }

    /**
     * Build a single plant at the given position. Dispatches to block stacking
     * or model building depending on the model name.
     */
    private int buildSinglePlant(
            WWorld world,
            WLayer floraLayer,
            FloraPlantDefinition plant,
            Vector3Int startPos,
            int waterDepth,
            FloraCategory category,
            Map<String, LayerChunkData> allChunkData,
            String group) {
        try {
            Map<String, String> buildParams = new HashMap<>();
            if (plant.getParameters() != null) {
                buildParams.putAll(plant.getParameters());
            }
            if (category != FloraCategory.LAND) {
                buildParams.put("waterLevel", String.valueOf(startPos.getY() - 1 + waterDepth));
                buildParams.put("waterDepth", String.valueOf(waterDepth));
            }

            ModelBuilderContext ctx;
            if (STACKED_MODEL.equals(plant.getModel())
                    || (plant.getModel() == null
                            && plant.getBlocks() != null
                            && !plant.getBlocks().isEmpty())) {
                ctx = buildBlockStack(world, floraLayer, plant.getBlocks(), startPos, group);
            } else {
                ctx = modelBuilderService.buildModel(
                        world, floraLayer, FLORA_MODELS_COLLECTION, plant.getModel(), startPos, buildParams, group);
            }

            for (Map.Entry<String, LayerChunkData> entry : ctx.getChunkDataMap().entrySet()) {
                LayerChunkData existing = allChunkData.get(entry.getKey());
                if (existing == null) {
                    allChunkData.put(entry.getKey(), entry.getValue());
                } else {
                    existing.getBlocks().addAll(entry.getValue().getBlocks());
                }
            }
            return ctx.getBlockCount();
        } catch (Exception e) {
            log.warn(
                    "Failed to build flora '{}' at ({},{},{}): {}",
                    plant.getName(),
                    startPos.getX(),
                    startPos.getY(),
                    startPos.getZ(),
                    e.getMessage());
            return 0;
        }
    }

    /**
     * Build a vertical block stack from a list of block types.
     */
    private ModelBuilderContext buildBlockStack(
            WWorld world, WLayer layer, List<String> blockTypes, Vector3Int startPos, String group)
            throws ModelBuilderException {
        if (blockTypes == null || blockTypes.isEmpty()) {
            throw new ModelBuilderException("Block stack has no block types");
        }

        ModelBuilderContext context = ModelBuilderContext.builder()
                .world(world)
                .layer(layer)
                .position(Vector3Int.builder()
                        .x(startPos.getX())
                        .y(startPos.getY())
                        .z(startPos.getZ())
                        .build())
                .random(new Random())
                .blockCount(0)
                .group(group)
                .fillBlockLevel(true)
                .startY(startPos.getY())
                .build();

        for (String blockType : blockTypes) {
            context.setBlockType(blockType);
            context.paintAtCursor();
            context.incrementY();
        }

        return context;
    }

    private LayerBlock findGroundBlock(
            String worldId,
            WLayer groundLayer,
            int worldX,
            int groundY,
            int worldZ,
            int chunkSize,
            Map<String, LayerChunkData> groundChunkCache) {
        if (groundLayer == null) return null;

        int cx = Math.floorDiv(worldX, chunkSize);
        int cz = Math.floorDiv(worldZ, chunkSize);
        String chunkKey = cx + ":" + cz;

        LayerChunkData chunkData = groundChunkCache.computeIfAbsent(
                chunkKey,
                key -> layerService
                        .loadTerrainChunk(worldId, groundLayer.getLayerDataId(), key)
                        .orElse(null));

        if (chunkData == null) return null;

        for (LayerBlock lb : chunkData.getBlocks()) {
            var pos = lb.getBlock().getPosition();
            if (pos.getX() == worldX && pos.getY() == groundY && pos.getZ() == worldZ) {
                return lb;
            }
        }
        return null;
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

    private HeightDataDto getHeightDataDto(
            String worldId,
            WLayer groundLayer,
            int worldX,
            int worldZ,
            int chunkSize,
            int defaultGroundLevel,
            Map<String, LayerChunkData> cache) {
        if (groundLayer == null) return new HeightDataDto(defaultGroundLevel, -1, null);

        int cx = Math.floorDiv(worldX, chunkSize);
        int cz = Math.floorDiv(worldZ, chunkSize);
        String chunkKey = cx + ":" + cz;

        LayerChunkData chunkData = cache.computeIfAbsent(
                chunkKey,
                key -> layerService
                        .loadTerrainChunk(worldId, groundLayer.getLayerDataId(), key)
                        .orElse(null));

        if (chunkData == null) return new HeightDataDto(defaultGroundLevel, -1, null);

        // heightData keys are world coordinates "worldX,worldZ"
        String heightKey = worldX + "," + worldZ;
        int[] heightData = chunkData.getHeightData().get(heightKey);
        if (heightData != null && heightData.length >= 2) {
            int groundLevel = heightData[0];
            int waterLevel = heightData[1]; // -1 = no water
            Integer maxHeight = heightData.length > 2 ? heightData[2] : null;
            return new HeightDataDto(groundLevel, waterLevel, maxHeight);
        }

        // Fallback: find max Y from blocks at this position
        int maxY = Integer.MIN_VALUE;
        for (LayerBlock lb : chunkData.getBlocks()) {
            var blockPos = lb.getBlock().getPosition();
            if (blockPos.getX() == worldX && blockPos.getZ() == worldZ) {
                maxY = Math.max(maxY, blockPos.getY());
            }
        }

        int fallbackLevel = maxY > Integer.MIN_VALUE ? maxY : defaultGroundLevel;
        return new HeightDataDto(fallbackLevel, -1, null);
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
