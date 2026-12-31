package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Area;
import de.mhus.nimbus.generated.types.AreaData;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.io.InputStream;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Service for layer overlay algorithm.
 * Merges multiple layers into a single chunk.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WLayerOverlayService {

    private final WLayerService layerService;
    private final WLayerTerrainRepository terrainRepository;
    private final WLayerModelRepository modelRepository;
    private final LayerModelResolver modelResolver;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final WWorldService worldService;
    private final de.mhus.nimbus.world.shared.world.WBlockTypeService blockTypeService;
    private final FaceVisibilityService faceVisibilityService;
    private final WHexGridService hexGridService;
    private final de.mhus.nimbus.world.shared.world.WChunkService chunkService;

    /**
     * Generate final chunk by overlaying all enabled layers.
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (format: "cx:cz")
     * @return Merged ChunkData or empty Optional if no layers
     */
    public Optional<ChunkData> generateChunk(String worldId, String chunkKey) {
        // Get all layers affecting this chunk (sorted by order)
        List<WLayer> layers = layerService.getLayersAffectingChunk(worldId, chunkKey);
        return generateChunk(worldId, chunkKey, layers);
    }

    /**
     * Generate final chunk by overlaying the given layers.
     * Used by the epoch-aware renderer to generate chunks from specific layer subsets.
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (format: "cx:cz")
     * @param layers   Pre-selected layers to overlay (sorted by order)
     * @return Merged ChunkData or empty Optional if no layers
     */
    public Optional<ChunkData> generateChunk(String worldId, String chunkKey, List<WLayer> layers) {
        return generateChunk(worldId, chunkKey, layers, List.of());
    }

    /**
     * Generate final chunk by overlaying the given layers with epoch-aware hex grid lookup.
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (format: "cx:cz")
     * @param layers   Pre-selected layers to overlay (sorted by order)
     * @param epoches  Epochs the chunk is rendered for, the first one selects the hex grid (empty = use first found)
     * @return Merged ChunkData or empty Optional if no layers
     */
    public Optional<ChunkData> generateChunk(
            String worldId, String chunkKey, List<WLayer> layers, List<Integer> epoches) {
        Integer epoch = epoches.isEmpty() ? null : epoches.getFirst();

        var world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        var chunkSize = (byte) world.getPublicData().getChunkSize();

        // Parse chunk coordinates
        String[] parts = chunkKey.split(":");
        if (parts.length != 2) {
            log.warn("Invalid chunk key format: {}", chunkKey);
            return Optional.empty();
        }

        int cx;
        int cz;
        try {
            cx = Integer.parseInt(parts[0]);
            cz = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            log.warn("Invalid chunk coordinates: {}", chunkKey, e);
            return Optional.empty();
        }

        if (layers.isEmpty()) {
            log.debug("No layers affecting chunk {}, returning empty", chunkKey);
            return Optional.empty();
        }

        // Initialize canvas: Map<"x,y,z", Block>
        Map<String, Block> blockMap = new HashMap<>();
        // Track block group and layer origin for WChunkInfo
        Map<String, String> blockGroups = new HashMap<>();
        Map<String, String> blockLayers = new HashMap<>();

        // Overlay each layer (bottom to top)
        for (WLayer layer : layers) {
            if (!layer.isEnabled()) {
                continue;
            }

            try {
                overlayTerrainLayer(layer, chunkKey, cx, cz, blockMap, blockGroups, blockLayers);
            } catch (Exception e) {
                log.error("Failed to overlay layer {} on chunk {}", layer.getName(), chunkKey, e);
            }
        }

        blockMap.values().forEach(BlockUtil::normalizeStatus);

        // Apply face visibility optimization before converting to ChunkData
        faceVisibilityService.apply(blockMap.values(), cx, cz, chunkSize, worldId);

        // Convert map to ChunkData
        ChunkData result = new ChunkData();
        result.setCx(cx);
        result.setCz(cz);
        result.setSize(chunkSize);

        result.setBlocks(new ArrayList<>(blockMap.values()));

        // Calculate height data
        Map<String, int[]> heightData = calculateHeightData(world, chunkSize, blockMap.values(), layers);
        result.setHeightData(heightData);
        if (calculateDeny(world, heightData)) result.setDeny(true);

        List<AreaData> areaData = calculateAreaData(world, cx, cz, epoch);
        result.setA(areaData);

        // Save WChunkInfo with block group and layer data
        chunkService.saveChunkInfo(worldId, chunkKey, epoches, blockGroups, blockLayers);

        log.debug("Generated chunk {} from {} layers, {} blocks", chunkKey, layers.size(), blockMap.size());

        return Optional.of(result);
    }

    private boolean calculateDeny(WWorld world, Map<String, int[]> heightData) {
        int chunkSize = world.getPublicData().getChunkSize();
        if (heightData.size() < chunkSize * chunkSize) // missed some chunk columns ... not good
        return true;
        int minHeight = (int) world.getPublicData().getStart().getY();

        // Check if any column has no GROUND block (minGroundLevel equals world minHeight)
        for (int[] data : heightData.values()) {
            if (data.length >= 2 && data[1] == minHeight) {
                return true;
            }
        }

        return false;
    }

    private List<AreaData> calculateAreaData(WWorld world, int cx, int cz, Integer epoch) {
        var hexes = HexMathUtil.getHexesForChunk(world, cx, cz);
        var mainHex = HexMathUtil.getDominantHexForChunk(world, cx, cz);
        var mainGridOpt = epoch != null
                ? hexGridService.findByWorldIdAndPosition(world.getWorldId(), mainHex, epoch)
                : hexGridService.findByWorldIdAndPosition(world.getWorldId(), mainHex);
        var chunkSize = world.getPublicData().getChunkSize();
        var minX = cx * chunkSize;
        var minZ = cz * chunkSize;
        var maxX = minX + chunkSize - 1;
        var maxZ = minZ + chunkSize - 1;

        List<AreaData> areaDataList = new ArrayList<>();
        for (var hex : hexes) {
            var gridOpt = epoch != null
                    ? hexGridService.findByWorldIdAndPosition(world.getWorldId(), hex, epoch)
                    : hexGridService.findByWorldIdAndPosition(world.getWorldId(), hex);
            if (gridOpt.isEmpty()) continue;
            var grid = gridOpt.get();
            if (grid.getAreas() == null) continue;
            for (var areaEntry : grid.getAreas().entrySet()) {
                try {
                    var area = TypeUtil.parseArea(areaEntry.getKey());
                    var areaData = deltaArea(area, minX, minZ, maxX, maxZ);
                    if (areaData == null) continue;
                    HashMap<String, String> p = grid.getParameters().entrySet().stream()
                            .filter(e -> e.getKey().startsWith("e_"))
                            .map(e -> new AreaEntry(e.getKey().substring(2), e.getValue()))
                            .collect(Collectors.toMap(
                                    Map.Entry::getKey, Map.Entry::getValue, (a, b) -> b, HashMap::new));
                    if (p.isEmpty()) continue;
                    p.put("grid", grid.getPosition());
                    areaData.setP(p);
                    areaDataList.add(areaData);
                } catch (Exception e) {
                    log.warn("Invalid area key in hex grid {}: {}", grid.getPosition(), areaEntry.getKey());
                    continue;
                }
            }
        }
        if (mainGridOpt.isPresent()) {
            var mainGrid = mainGridOpt.get();
            var areaData = new AreaData();
            areaData.setA(TypeUtil.vector3(minX, 0, minZ));
            areaData.setB(TypeUtil.vector3(maxX, 0, maxZ));
            HashMap<String, String> p = new HashMap<>();
            p.put("grid", mainGrid.getPosition());
            if (mainGrid.getPublicData().getTitle() != null)
                p.put("title", mainGrid.getPublicData().getTitle());
            areaData.setP(p);
            if (p.size() > 1) // more then grid
            areaDataList.add(areaData);
        }
        return areaDataList;
    }

    private AreaData deltaArea(Area area, int minX, int minZ, int maxX, int maxZ) {
        var areaMin = area.getPosition();
        var areaSize = area.getSize();
        var areaMaxX = areaMin.getX() + areaSize.getX() - 1;
        var areaMaxZ = areaMin.getZ() + areaSize.getZ() - 1;

        var deltaMinX = Math.max(areaMin.getX(), minX);
        var deltaMinZ = Math.max(areaMin.getZ(), minZ);
        var deltaMaxX = Math.min(areaMaxX, maxX);
        var deltaMaxZ = Math.min(areaMaxZ, maxZ);

        if (deltaMinX > deltaMaxX || deltaMinZ > deltaMaxZ) {
            return null; // No overlap
        }

        AreaData deltaArea = new AreaData();
        // point A
        Vector3Int positionA = new Vector3Int();
        positionA.setX(deltaMinX);
        positionA.setY(0);
        positionA.setZ(deltaMinZ);
        deltaArea.setA(positionA);

        Vector3Int positionB = new Vector3Int();
        positionB.setX(deltaMaxX);
        positionB.setY(0);
        positionB.setZ(deltaMaxZ);
        deltaArea.setB(positionB);

        return deltaArea;
    }

    /**
     * Overlay terrain layer onto block map.
     *
     * NEW CONCEPT:
     * - For GROUND layers: Load directly from WLayerTerrain storage
     * - For MODEL layers: First merge all WLayerModel documents into terrain data,
     *   then overlay the merged terrain data
     */
    private void overlayTerrainLayer(
            WLayer layer,
            String chunkKey,
            int cx,
            int cz,
            Map<String, Block> blockMap,
            Map<String, String> blockGroups,
            Map<String, String> blockLayers) {
        // Load terrain chunk from storage
        Optional<WLayerTerrain> terrainOpt = terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(
                layer.getWorldId(), layer.getLayerDataId(), chunkKey);

        if (terrainOpt.isEmpty()) {
            // For MODEL layers, terrain might not exist yet - need to generate from models
            if (layer.getLayerType() == LayerType.MODEL) {
                overlayModelLayersToTerrain(layer, chunkKey, cx, cz, blockMap, blockGroups, blockLayers);
            } else {
                log.trace("No terrain data for layer {} chunk {}", layer.getName(), chunkKey);
            }
            return;
        }

        WLayerTerrain terrain = terrainOpt.get();
        if (terrain.getStorageId() == null) {
            log.warn("Terrain chunk has no storageId: layer={} chunk={}", layer.getName(), chunkKey);
            return;
        }

        // Load chunk data from storage
        try (InputStream stream = storageService.load(terrain.getStorageId())) {
            if (stream == null) {
                log.warn("Failed to load terrain storage: {}", terrain.getStorageId());
                return;
            }

            // Decompress if needed
            LayerChunkData chunkData;
            if (terrain.isCompressed()) {
                try (var dataStream = new java.util.zip.GZIPInputStream(stream)) {
                    chunkData = objectMapper.readValue(dataStream, LayerChunkData.class);
                }
            } else {
                chunkData = objectMapper.readValue(stream, LayerChunkData.class);
            }

            // Overlay blocks (later blocks overwrite earlier ones)
            if (chunkData.getBlocks() != null) {
                for (LayerBlock layerBlock : chunkData.getBlocks()) {
                    if (layerBlock.getBlock() == null || layerBlock.getBlock().getPosition() == null) {
                        continue;
                    }

                    Block block = layerBlock.getBlock();
                    String key = blockKey(block.getPosition());

                    blockMap.put(key, block); // Overwrite previous layer
                    blockLayers.put(key, layer.getName());
                    if (layerBlock.getGroup() != null) {
                        blockGroups.put(key, layerBlock.getGroup());
                    } else {
                        blockGroups.remove(key); // Clear group from previous layer
                    }
                }
            }

            log.trace(
                    "Overlaid terrain layer {}: {} blocks",
                    layer.getName(),
                    chunkData.getBlocks() != null ? chunkData.getBlocks().size() : 0);

        } catch (Exception e) {
            log.error("Failed to load terrain layer {} chunk {}", layer.getName(), chunkKey, e);
        }
    }

    /**
     * Overlay all model layers (WLayerModel documents) into terrain for a chunk.
     *
     * NEW CONCEPT:
     * - All WLayerModel documents with the same layerDataId are merged
     * - Each WLayerModel has its own mount point
     * - Result is overlaid onto the blockMap
     */
    private void overlayModelLayersToTerrain(
            WLayer layer,
            String chunkKey,
            int cx,
            int cz,
            Map<String, Block> blockMap,
            Map<String, String> blockGroups,
            Map<String, String> blockLayers) {
        // Load all models for this layerDataId (already sorted by order)
        List<WLayerModel> models = modelRepository.findByLayerDataIdOrderByOrder(layer.getLayerDataId());

        if (models.isEmpty()) {
            log.trace("No model data for layer {}", layer.getName());
            return;
        }

        var worldId = layer.getWorldId();
        var world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        var chunkSize = (byte) world.getPublicData().getChunkSize();

        // Calculate chunk bounds
        int chunkMinX = cx * chunkSize;
        int chunkMaxX = chunkMinX + chunkSize - 1;
        int chunkMinZ = cz * chunkSize;
        int chunkMaxZ = chunkMinZ + chunkSize - 1;

        int totalOverlaidCount = 0;

        // Process each model (already sorted by order)
        for (WLayerModel model : models) {
            // The terrain of a transferred model is known, it has no block in other chunks
            List<String> terrainChunks = model.getTerrainChunks();
            if (terrainChunks != null && !terrainChunks.isEmpty() && !terrainChunks.contains(chunkKey)) {
                continue;
            }

            // Overlay blocks that fall within chunk bounds
            int overlaidCount = 0;
            for (LayerBlock layerBlock : modelResolver.resolveWorldBlocks(model)) {
                Block worldBlock = layerBlock.getBlock();
                Vector3Int position = worldBlock.getPosition();
                if (position.getX() < chunkMinX
                        || position.getX() > chunkMaxX
                        || position.getZ() < chunkMinZ
                        || position.getZ() > chunkMaxZ) {
                    continue;
                }
                String key = blockKey(position);
                blockMap.put(key, worldBlock);
                blockLayers.put(key, layer.getName() + ":" + model.getName());
                if (layerBlock.getGroup() != null) {
                    blockGroups.put(key, layerBlock.getGroup());
                } else {
                    blockGroups.remove(key);
                }
                overlaidCount++;
            }

            totalOverlaidCount += overlaidCount;
            log.trace("Overlaid model {} (order={}): {} blocks", model.getName(), model.getOrder(), overlaidCount);
        }

        log.trace(
                "Overlaid {} model layers for layer {}: {} total blocks",
                models.size(),
                layer.getName(),
                totalOverlaidCount);
    }

    /**
     * Generate block key from position.
     */
    private String blockKey(Vector3Int pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /**
     * Calculate height data for chunk.
     * Format: Map key "worldX,worldZ" -> [groundLevel, waterLevel (-1=none), maxHeight?]
     *
     * @param world World for block type lookups
     * @param chunkSize Chunk size
     * @param blocks All blocks in the chunk
     * @param layers All layers (to find baseGround layer)
     * @return Height data map
     */
    private Map<String, int[]> calculateHeightData(
            WWorld world, int chunkSize, Collection<Block> blocks, List<WLayer> layers) {
        int maxHeight = (int) world.getPublicData().getStop().getY();
        int minHeight = (int) world.getPublicData().getStart().getY();
        var worldId = WorldId.of(world.getWorldId()).orElseThrow();

        // Group blocks by column (x, z) using world coordinates
        Map<String, ColumnData> columns = new HashMap<>();

        // Cache for BlockTypes to improve performance
        Map<String, Optional<WBlockType>> blockTypeCache = new HashMap<>();

        for (Block block : blocks) {
            if (block.getPosition() == null) continue;

            int worldX = (int) block.getPosition().getX();
            int worldZ = (int) block.getPosition().getZ();
            String columnKey = worldX + "," + worldZ;

            ColumnData column =
                    columns.computeIfAbsent(columnKey, k -> new ColumnData(worldX, worldZ, minHeight, maxHeight));
            column.addBlock(block);

            // Check block type: GROUND blocks for ground levels, WATER/LAVA for water level
            if (block.getBlockTypeId() != null) {
                // Use cache to avoid repeated database lookups
                var blockType = blockTypeCache.computeIfAbsent(
                        block.getBlockTypeId(), blockTypeId -> blockTypeService.findByBlockId(worldId, blockTypeId));

                if (blockType.isPresent() && blockType.get().getPublicData() != null) {
                    BlockTypeType type = blockType.get().getPublicData().getType();
                    int y = (int) block.getPosition().getY();

                    if (type == BlockTypeType.GROUND) {
                        // Track min and max ground levels for GROUND type blocks
                        if (column.minGroundLevel == minHeight || y < column.minGroundLevel) {
                            column.minGroundLevel = y;
                        }
                        if (column.maxGroundLevel == maxHeight || y > column.maxGroundLevel) {
                            column.maxGroundLevel = y;
                        }
                    } else if (type == BlockTypeType.WATER || type == BlockTypeType.LAVA) {
                        // Track water level (highest water/lava block)
                        if (column.waterLevel == null || y > column.waterLevel) {
                            column.waterLevel = y;
                        }
                    }
                }
            }
        }

        // Convert to Map with key format "worldX,worldZ" (world coordinates)
        // Format: [groundLevel, waterLevel (-1=none), maxHeight?]
        Map<String, int[]> heightDataMap = new HashMap<>();
        for (ColumnData column : columns.values()) {
            String key = column.x + "," + column.z;
            int waterVal = column.waterLevel != null ? column.waterLevel : -1;
            heightDataMap.put(key, new int[] {column.maxGroundLevel, waterVal});
        }

        return heightDataMap;
    }

    /**
     * Helper class to track column data during height calculation.
     */
    private static class ColumnData {
        final int x;
        final int z;
        final int maxHeight;
        final int minHeight;
        int minGroundLevel;
        int maxGroundLevel;
        Integer waterLevel;

        ColumnData(int x, int z, int minHeight, int maxHeight) {
            this.x = x;
            this.z = z;
            this.minHeight = minHeight;
            this.minGroundLevel = minHeight;
            this.maxHeight = maxHeight;
            this.maxGroundLevel = maxHeight;
        }

        void addBlock(Block block) {
            // Track blocks for future use if needed
        }
    }

    private static class AreaEntry implements Map.Entry<String, String> {
        private final String key;
        private String value;

        public AreaEntry(String key, String value) {
            this.key = key;
            this.value = value;
        }

        @Override
        public String getKey() {
            return key;
        }

        @Override
        public String getValue() {
            return value;
        }

        @Override
        public String setValue(String value) {
            String old = this.value;
            this.value = value;
            return old;
        }
    }
}
