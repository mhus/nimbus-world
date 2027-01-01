package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.flat.water.FlatWater;
import de.mhus.nimbus.world.generator.flat.water.WaterSlope;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.generator.WFlatService;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.TerrainCommitService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.stereotype.Service;

/**
 * Service for exporting WFlat to WLayer GROUND type.
 * Handles conversion from flat terrain data to layer chunks.
 * Marks modified chunks as dirty for regeneration.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class FlatExportService {

    private final WFlatService flatService;
    private final WLayerService layerService;
    private final WWorldService worldService;
    private final TerrainCommitService commitService;
    private final WBlockTypeService blockTypeService;
    private final WChunkService chunkService;

    private static final String[] NO_EXTRA_BLOCKS = new String[256];

    // Check all 8 neighbors
    static final int[][] SIBLING_OFFSETS = {{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};

    /**
     * Export WFlat to a WLayer of type GROUND.
     * Only exports columns that are set (not 0/NOT_SET and not 255).
     * Material 255 is treated like NOT_SET (not exported, not deleted on target).
     * Fills columns down to lowest sibling level to avoid holes.
     *
     * @param flatId Flat identifier (database ID)
     * @param worldId World identifier
     * @param layerName Name of the target GROUND layer
     * @param smoothCorners If true, smooths corners of top GROUND blocks based on neighbors
     * @return Number of exported columns
     * @throws IllegalArgumentException if flat, world, or layer not found, or layer is not GROUND type
     */
    public int exportToLayer(String flatId, String worldId, String layerName, boolean smoothCorners) {
        log.info(
                "Exporting flat to layer: flatId={}, worldId={}, layerName={}, smoothCorners={}",
                flatId,
                worldId,
                layerName,
                smoothCorners);

        // Load flat
        WFlat flat = flatService
                .findById(flatId)
                .orElseThrow(() -> new IllegalArgumentException("Flat not found: " + flatId));

        // Load world
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));

        // Load layer
        WLayer layer = layerService
                .findByWorldIdAndName(worldId, layerName)
                .orElseThrow(() -> new IllegalArgumentException("Layer not found: " + layerName));

        // Validate layer type
        if (layer.getLayerType() != LayerType.GROUND) {
            throw new IllegalArgumentException("Layer must be of type GROUND, but is: " + layer.getLayerType());
        }

        int[] columns = new int[2];
        TerrainCommitService.CommitResult written = commitService.commit(layer, sourceOf(flat), () -> {
            Calculation calculation = calculate(flat, world, layer, smoothCorners, new BitSet());
            columns[0] = calculation.exportedColumns();
            columns[1] = calculation.skippedColumns();
            return calculation.chunks();
        });

        log.info(
                "Export complete: flatId={}, exported={} columns, skipped={} columns, modified={} chunks",
                flatId,
                columns[0],
                columns[1],
                written.chunks());

        return columns[0];
    }

    /** Marks the changes of the terrain that come from a flat, they are not the work of a user. */
    public static String sourceOf(WFlat flat) {
        return "flat:" + flat.getFlatId();
    }

    /** Content of all chunks below a flat after its export. */
    public record Calculation(Map<String, LayerChunkData> chunks, int exportedColumns, int skippedColumns) {}

    /**
     * Calculate the export of a flat into a GROUND layer without writing anything.
     *
     * @param unchanged columns that stay as they are in the layer, by their index in the flat
     */
    public Calculation calculate(WFlat flat, WWorld world, WLayer layer, boolean smoothCorners, BitSet unchanged) {
        return calculate(
                flat,
                world,
                key -> layerService.loadTerrainChunk(world.getWorldId(), layer.getLayerDataId(), key),
                smoothCorners,
                unchanged);
    }

    /** @param source content of the layer before the export, by chunk key. It is changed */
    public Calculation calculate(
            WFlat flat,
            WWorld world,
            Function<String, Optional<LayerChunkData>> source,
            boolean smoothCorners,
            BitSet unchanged) {
        String flatId = flat.getFlatId();
        String worldId = world.getWorldId();
        WorldId worldIdObj = WorldId.of(worldId).orElseThrow();

        // Map to store modified chunks: chunkKey -> LayerChunkData
        Map<String, LayerChunkData> modifiedChunks = new HashMap<>();
        Map<String, Optional<ChunkData>> blockChunks = new HashMap<>();

        // BlockType cache for this export (to avoid repeated lookups)
        Map<String, WBlockType> blockTypeCache = new HashMap<>();
        WorldId wid = WorldId.of(worldId).orElse(null);

        // Pre-build extraBlocks cache: "x/z" -> String[] (indexed by Y)
        // This avoids repeated iteration through all extraBlocks for each column
        Map<String, String[]> extraBlocksCache = buildExtraBlocksCache(flat);
        WaterSlope waterSlope = new WaterSlope(flat, new FlatWater(flat));

        int exportedColumns = 0;
        int skippedColumns = 0;

        long pointCount = (long) flat.getSizeX() * (long) flat.getSizeZ();

        // Iterate over all columns in the flat
        for (int localX = 0; localX < flat.getSizeX(); localX++) {
            for (int localZ = 0; localZ < flat.getSizeZ(); localZ++) {

                if (pointCount-- % 10000 == 0) {
                    log.info(
                            "Export progress: flatId={}, exported={} columns, skipped={} columns, remaining={} columns",
                            flatId,
                            exportedColumns,
                            skippedColumns,
                            pointCount);
                }
                if (unchanged.get(localX + localZ * flat.getSizeX())) {
                    skippedColumns++;
                    continue;
                }

                // Calculate world coordinates
                int worldX = flat.getMountX() + localX;
                int worldZ = flat.getMountZ() + localZ;

                // Calculate chunk coordinates
                int chunkX = world.getChunkX(worldX);
                int chunkZ = world.getChunkZ(worldZ);
                String chunkKey = TypeUtil.toStringChunkCoord(chunkX, chunkZ);

                // Get or create chunk data
                LayerChunkData layerChunkData = modifiedChunks.computeIfAbsent(chunkKey, key -> {
                    // Try to load existing chunk
                    Optional<LayerChunkData> existing = source.apply(key);
                    if (existing.isPresent()) {
                        removeExportedColumns(existing.get(), flat, unchanged);
                        return existing.get();
                    } else {
                        // Create new chunk
                        return LayerChunkData.builder()
                                .cx(chunkX)
                                .cz(chunkZ)
                                .blocks(new ArrayList<>())
                                .build();
                    }
                });
                Optional<ChunkData> chunkDataOpt =
                        blockChunks.computeIfAbsent(chunkKey, key -> loadChunk(flat, worldIdObj, key));
                ChunkData chunkData = chunkDataOpt.orElseGet(
                        () -> ChunkData.builder().blocks(new ArrayList<>()).build());

                // Check if column is set or has material 255 (treated like NOT_SET)
                int columnMaterial = flat.getColumn(localX, localZ);
                if (columnMaterial == WFlat.MATERIAL_NOT_SET || columnMaterial == WFlat.MATERIAL_NOT_SET_MUTABLE) {
                    if (isOneAroundSet(flat, localX, localZ)) {
                        // NOT_SET or Material 255: Keep existing blocks, but fill down if neighbors are lower
                        handleNotSetColumn(
                                chunkData,
                                layerChunkData,
                                worldX,
                                worldZ,
                                flat,
                                localX,
                                localZ,
                                world,
                                worldId,
                                blockChunks,
                                worldIdObj);
                        skippedColumns++;
                        continue;
                    } else {
                        skippedColumns++;
                        continue;
                    }
                }

                // Column is set - process normally
                // Get level from flat
                int level = flat.getLevel(localX, localZ);

                // Get block type from column definition
                WFlat.MaterialDefinition columnDef = flat.getColumnMaterial(localX, localZ);
                if (columnDef == null) {
                    columnDef = flat.getMaterial(FlatMaterialService.BEDROCK);
                }
                if (columnDef == null) {
                    log.warn("Column definition not found for column at ({}, {}), skipping", localX, localZ);
                    skippedColumns++;
                    continue;
                }

                // Find lowest sibling level to avoid holes
                int lowestSiblingLevel =
                        findLowestSiblingLevel(flat, localX, localZ, chunkData, world, blockChunks, worldIdObj);

                if (lowestSiblingLevel != WFlat.LEVEL_NOT_SET) {
                    // Fill column from level down to lowestSiblingLevel
                    fillColumn(
                            layerChunkData,
                            worldX,
                            worldZ,
                            level,
                            lowestSiblingLevel,
                            columnDef,
                            flat,
                            smoothCorners,
                            blockTypeCache,
                            wid,
                            localX,
                            localZ,
                            extraBlocksCache,
                            waterSlope);
                    exportedColumns++;
                } else {
                    skippedColumns++;
                    fillColumn(
                            layerChunkData,
                            worldX,
                            worldZ,
                            level,
                            world.getGroundLevel(),
                            columnDef,
                            flat,
                            smoothCorners,
                            blockTypeCache,
                            wid,
                            localX,
                            localZ,
                            extraBlocksCache,
                            waterSlope);
                }
            }
        }

        return new Calculation(modifiedChunks, exportedColumns, skippedColumns);
    }

    private Optional<ChunkData> loadChunk(WFlat flat, WorldId worldId, String chunkKey) {
        return flat.getEpoch() == null
                ? chunkService.loadChunkData(worldId, chunkKey, false)
                : chunkService.loadChunkData(worldId, chunkKey, false, flat.getEpoch());
    }

    private boolean isOneAroundSet(WFlat flat, int localX, int localZ) {
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                if (i == 0 && j == 0) continue; // skip self
                int columnMaterial = flat.getColumnRobust(localX + i, localZ + j);
                if (columnMaterial != WFlat.MATERIAL_OUT_OF_BOUND
                        && columnMaterial != WFlat.MATERIAL_NOT_SET
                        && columnMaterial != WFlat.MATERIAL_NOT_SET_MUTABLE) return true;
            }
        }
        return false;
    }

    /**
     * Handle NOT_SET column (material 0 or 255): Keep top GROUND block, delete all blocks below, fill down if neighbors are lower.
     * This prevents gaps between old high blocks and new lower blocks.
     * Only considers GROUND type blocks for filling.
     * Material 255 is treated the same as NOT_SET (material 0).
     */
    private void handleNotSetColumn(
            ChunkData chunkData,
            LayerChunkData layerChunkData,
            int worldX,
            int worldZ,
            WFlat flat,
            int localX,
            int localZ,
            WWorld world,
            String worldId,
            Map<String, Optional<ChunkData>> blockChunks,
            WorldId worldIdObj) {
        if (findGroundBlockType(chunkData, worldX, worldZ, worldId) == null
                && getBlocksAtLevel(layerChunkData, worldX, worldZ).isEmpty()) {
            // Nothing is there, so there is no side to close
            return;
        }

        // Determine existing level: prefer flat level (from edge blending/filling) over stale chunk data
        String topBlockDefString = null;
        int existingLevel = -1;

        // First: check if flat has a valid level (set by edge blending/filling)
        int flatLevel = flat.getLevelRobust(localX, localZ);
        if (flatLevel > 0) {
            existingLevel = flatLevel;
            // The side becomes visible if the flat is lower, so it has to look like the ground above it
            topBlockDefString = findBlockType(layerChunkData, worldX, flatLevel, worldZ);
            if (topBlockDefString == null) {
                topBlockDefString = findGroundBlockType(chunkData, worldX, worldZ, worldId);
            }
            if (topBlockDefString == null) {
                topBlockDefString = flat.getMaterial(FlatMaterialService.BEDROCK) != null
                        ? flat.getMaterial(FlatMaterialService.BEDROCK).getBlockDef()
                        : "n:b";
            }
        }

        // Fallback: check chunk data for existing GROUND blocks
        if (existingLevel == -1) {
            existingLevel = findHighestGroundBlockAtPosition(chunkData, worldX, worldZ, worldId);
            if (existingLevel == -1) {
                log.debug("No level found at ({},{}) for NOT_SET column", worldX, worldZ);
                existingLevel = findLowestSiblingLevel(flat, localX, localZ, chunkData, world, blockChunks, worldIdObj);
                if (existingLevel == WFlat.LEVEL_NOT_SET) {
                    existingLevel = world.getGroundLevel();
                }
                topBlockDefString = flat.getMaterial(FlatMaterialService.BEDROCK) != null
                        ? flat.getMaterial(FlatMaterialService.BEDROCK).getBlockDef()
                        : "n:b";
            } else {
                // Get the block type from the highest existing GROUND block
                topBlockDefString = getBlockDefAtPosition(chunkData, worldX, worldZ, existingLevel);
                if (Strings.isBlank(topBlockDefString)) {
                    topBlockDefString = flat.getMaterial(FlatMaterialService.BEDROCK) != null
                            ? flat.getMaterial(FlatMaterialService.BEDROCK).getBlockDef()
                            : "n:b";
                }
            }
        }
        if (Strings.isBlank(topBlockDefString)) {
            log.debug(
                    "Could not determine top block definition for NOT_SET column at ({},{}), using default",
                    worldX,
                    worldZ);
            topBlockDefString = "n:b";
        }

        // Parse block definition
        Optional<BlockDef> topBlockDefOpt = BlockDef.of(topBlockDefString);
        if (topBlockDefOpt.isEmpty()) {
            log.warn("Invalid block definition for NOT_SET column: {}", topBlockDefString);
            return;
        }
        BlockDef topBlockDef = topBlockDefOpt.get();
        if (GroundHeights.isWater(topBlockDef.getBlockTypeId())) {
            log.debug("Top block is water for NOT_SET column at ({},{}), using bedrock instead", worldX, worldZ);
            topBlockDef = BlockDef.of(
                            flat.getMaterial(FlatMaterialService.BEDROCK).getBlockDef())
                    .orElseThrow();
        }

        Set<Integer> blockLevels = getBlocksAtLevel(layerChunkData, worldX, worldZ);

        // Find lowest sibling level (from neighbors)
        int lowestSiblingLevel =
                findLowestSiblingLevel(flat, localX, localZ, chunkData, world, blockChunks, worldIdObj);
        if (lowestSiblingLevel == WFlat.LEVEL_NOT_SET) {
            if (blockLevels.isEmpty()) return; // do not fill down if no siblings
            lowestSiblingLevel = blockLevels.stream().min(Integer::compareTo).orElse(WFlat.LEVEL_NOT_SET);
        }
        // If neighbors are lower, fill down to avoid gaps
        if (lowestSiblingLevel < existingLevel) {
            // Determine which sides need filling (which neighbors are lowest)

            // Fill down from existingLevel-1 to lowestSiblingLevel
            for (int y = existingLevel - 1; y >= lowestSiblingLevel; y--) {
                // Create new block with same type as top block
                if (blockLevels.contains(y)) {
                    continue; // ignore existing blocks, do not overwrite
                }

                BlockMetadata metadata = BlockMetadata.builder().title("ns").build();
                Block block = Block.builder()
                        .position(Vector3Int.builder().x(worldX).y(y).z(worldZ).build())
                        .metadata(metadata)
                        .build();

                topBlockDef.fillBlock(block);

                // Determine groupId (fill blocks are not top blocks, so groupId is null)
                String groupId = null;

                // Add to chunk
                LayerBlock layerBlock =
                        LayerBlock.builder().block(block).group(groupId).build();
                layerChunkData.getBlocks().add(layerBlock);
            }

            log.trace(
                    "Filled NOT_SET column at ({},{}) from {} down to {} with block type {}",
                    worldX,
                    worldZ,
                    existingLevel - 1,
                    lowestSiblingLevel,
                    topBlockDefString);
        }
    }

    /** Block type and status of a block in the layer, null if there is none. */
    private static String findBlockType(LayerChunkData chunkData, int worldX, int y, int worldZ) {
        return chunkData.getBlocks().stream()
                .map(LayerBlock::getBlock)
                .filter(block -> block != null && block.getPosition() != null)
                .filter(block -> block.getPosition().getX() == worldX
                        && block.getPosition().getY() == y
                        && block.getPosition().getZ() == worldZ)
                .map(FlatExportService::toBlockDef)
                .findFirst()
                .orElse(null);
    }

    /** Block type with the status, unless it is the default. */
    static String toBlockDef(Block block) {
        return block.getBlockTypeId() + (BlockUtil.isStatusDefault(block.getStatus()) ? "" : "@s:" + block.getStatus());
    }

    /** Block type and status of the ground surface, null if there is no ground. */
    private String findGroundBlockType(ChunkData chunkData, int worldX, int worldZ, String worldId) {
        int level = findHighestGroundBlockAtPosition(chunkData, worldX, worldZ, worldId);
        return chunkData.getBlocks().stream()
                .filter(block -> block != null && block.getPosition() != null)
                .filter(block -> block.getPosition().getX() == worldX
                        && block.getPosition().getY() == level
                        && block.getPosition().getZ() == worldZ)
                .map(FlatExportService::toBlockDef)
                .findFirst()
                .orElse(null);
    }

    /**
     * Get block definition string at a specific position.
     */
    private String getBlockDefAtPosition(ChunkData chunkData, int worldX, int worldZ, int y) {
        for (Block block : chunkData.getBlocks()) {
            if (block == null || block.getPosition() == null) {
                continue;
            }
            Vector3Int pos = block.getPosition();
            if (pos.getX() == worldX && pos.getY() == y && pos.getZ() == worldZ) {
                // Reconstruct blockDef string from block
                return reconstructBlockDef(block);
            }
        }
        return null;
    }

    /**
     * Reconstruct a blockDef string from a Block.
     * Format: blockTypeId@s:state@r:rx,ry@l:level@f:faceVisibility
     */
    private String reconstructBlockDef(Block block) {
        StringBuilder sb = new StringBuilder();
        sb.append(block.getBlockTypeId());

        String status = block.getStatus();
        if (BlockUtil.isStatus(status)) {
            sb.append("@s:").append(status);
        }

        if (block.getRotation() != null) {
            sb.append("@r:")
                    .append(block.getRotation().getX())
                    .append(",")
                    .append(block.getRotation().getY());
        }

        if (block.getLevel() != null) {
            sb.append("@l:").append(block.getLevel());
        }

        if (block.getFaceVisibility() != null) {
            sb.append("@f:").append(block.getFaceVisibility());
        }

        return sb.toString();
    }

    /**
     * Delete all blocks below a specific level in a column.
     * Keeps blocks at and above the specified level.
     */
    private Set<Integer> getBlocksAtLevel(LayerChunkData chunkData, int worldX, int worldZ) {
        final Set<Integer> result = new HashSet<>();
        chunkData.getBlocks().forEach(layerBlock -> {
            Block block = layerBlock.getBlock();
            if (block == null || block.getPosition() == null) {
                return;
            }
            Vector3Int pos = block.getPosition();
            // Remove if same X,Z and Y < keepLevel
            if (pos.getX() == worldX && pos.getZ() == worldZ) {
                result.add(pos.getY());
            }
        });
        return result;
    }

    /** Remove the blocks of all columns that are written again, in one pass over the chunk. */
    private static void removeExportedColumns(LayerChunkData chunkData, WFlat flat, BitSet unchanged) {
        chunkData.getBlocks().removeIf(layerBlock -> {
            Block block = layerBlock.getBlock();
            return block != null
                    && block.getPosition() != null
                    && isExported(
                            flat,
                            block.getPosition().getX() - flat.getMountX(),
                            block.getPosition().getZ() - flat.getMountZ(),
                            unchanged);
        });
    }

    private static boolean isExported(WFlat flat, int localX, int localZ, BitSet unchanged) {
        int column = flat.getColumnRobust(localX, localZ);
        return column != WFlat.MATERIAL_OUT_OF_BOUND
                && column != WFlat.MATERIAL_NOT_SET
                && column != WFlat.MATERIAL_NOT_SET_MUTABLE
                && !unchanged.get(localX + localZ * flat.getSizeX())
                && (flat.getMaterial(column) != null || flat.getMaterial(FlatMaterialService.BEDROCK) != null);
    }

    /**
     * Find lowest level of sibling (neighboring) columns to avoid creating holes.
     * Checks all 8 neighboring positions in the flat.
     *
     * @return Lowest sibling level, or 0 if no neighbors found
     */
    private int findLowestSiblingLevel(
            WFlat flat,
            int localX,
            int localZ,
            ChunkData chunkData,
            WWorld world,
            Map<String, Optional<ChunkData>> blockChunks,
            WorldId worldIdObj) {
        int lowestLevel = Integer.MAX_VALUE;
        boolean foundSibling = false;

        for (int[] offset : SIBLING_OFFSETS) {
            int neighborX = localX + offset[0];
            int neighborZ = localZ + offset[1];

            // Check if neighbor is within flat bounds
            if (neighborX >= 0 && neighborX < flat.getSizeX() && neighborZ >= 0 && neighborZ < flat.getSizeZ()) {

                int columnMaterial = flat.getColumnRobust(neighborX, neighborZ);
                if (columnMaterial != WFlat.MATERIAL_OUT_OF_BOUND
                        && columnMaterial != WFlat.MATERIAL_NOT_SET
                        && columnMaterial != WFlat.MATERIAL_NOT_SET_MUTABLE) {
                    // Column is SET - use flat level (reliable)
                    if (flat.getLevelRobust(neighborX, neighborZ) > WFlat.LEVEL_NOT_SET) {
                        int neighborLevel = flat.getLevel(neighborX, neighborZ);
                        if (neighborLevel < lowestLevel) {
                            lowestLevel = neighborLevel;
                            foundSibling = true;
                        }
                    }
                } else {
                    // Column is NOT_SET - prefer flat level (from edge blending/filling) over chunk data
                    int neighborFlatLevel = flat.getLevelRobust(neighborX, neighborZ);
                    if (neighborFlatLevel > 0) {
                        if (neighborFlatLevel < lowestLevel) {
                            lowestLevel = neighborFlatLevel;
                            foundSibling = true;
                        }
                    } else {
                        // Flat has no level - fall back to chunk data
                        int worldNX = flat.getMountX() + neighborX;
                        int worldNZ = flat.getMountZ() + neighborZ;
                        int existingLevel = findHighestBlockAtPositionCrossChunk(
                                flat, worldNX, worldNZ, world, blockChunks, worldIdObj);
                        if (existingLevel != -1 && existingLevel < lowestLevel) {
                            lowestLevel = existingLevel;
                            foundSibling = true;
                        }
                    }
                }
            } else {
                // Check in existing chunk data (outside flat bounds, cross-chunk)
                int worldX = flat.getMountX() + neighborX;
                int worldZ = flat.getMountZ() + neighborZ;
                int existingLevel =
                        findHighestBlockAtPositionCrossChunk(flat, worldX, worldZ, world, blockChunks, worldIdObj);
                if (existingLevel != -1 && existingLevel < lowestLevel) {
                    lowestLevel = existingLevel;
                    foundSibling = true;
                }
            }
        }

        return foundSibling ? lowestLevel : 0;
    }

    /**
     * Find highest block Y at a specific X,Z position, resolving across chunk boundaries.
     * Determines the correct chunk for the given world coordinates and looks up blocks there.
     *
     * @return Highest Y coordinate, or -1 if no block found
     */
    private int findHighestBlockAtPositionCrossChunk(
            WFlat flat,
            int worldX,
            int worldZ,
            WWorld world,
            Map<String, Optional<ChunkData>> blockChunks,
            WorldId worldIdObj) {
        int chunkX = world.getChunkX(worldX);
        int chunkZ = world.getChunkZ(worldZ);
        String chunkKey = TypeUtil.toStringChunkCoord(chunkX, chunkZ);

        Optional<ChunkData> chunkDataOpt =
                blockChunks.computeIfAbsent(chunkKey, key -> loadChunk(flat, worldIdObj, key));

        if (chunkDataOpt.isEmpty()) {
            return -1;
        }

        return findHighestBlockAtPosition(chunkDataOpt.get(), worldX, worldZ);
    }

    /**
     * Find highest block Y at a specific X,Z position in chunk data.
     *
     * @return Highest Y coordinate, or -1 if no block found
     */
    private int findHighestBlockAtPosition(ChunkData chunkData, int worldX, int worldZ) {
        int highestY = -1;

        for (Block block : chunkData.getBlocks()) {
            if (block == null || block.getPosition() == null) {
                continue;
            }

            Vector3Int pos = block.getPosition();
            if (pos.getX() == worldX && pos.getZ() == worldZ) {
                if (pos.getY() > highestY) {
                    highestY = pos.getY();
                }
            }
        }

        return highestY;
    }

    /**
     * Find highest GROUND type block Y at a specific X,Z position in chunk data.
     * Only considers blocks with BlockTypeType.GROUND.
     *
     * @param chunkData Chunk data to search
     * @param worldX World X coordinate
     * @param worldZ World Z coordinate
     * @param worldId World identifier for block type lookup
     * @return Highest Y coordinate of GROUND block, or -1 if no GROUND block found
     */
    private int findHighestGroundBlockAtPosition(ChunkData chunkData, int worldX, int worldZ, String worldId) {

        var heightData = chunkData.getHeightData();
        if (heightData != null && !heightData.isEmpty()) {
            var key = BlockUtil.positionKey(worldX, worldZ);
            int[] heights = heightData.get(key);
            if (heights != null && heights.length > 0) {
                return heights[0];
            }
        }

        return -1;
    }

    /**
     * Fill a column with blocks from level down to lowestSiblingLevel.
     * Uses column definition to determine block types.
     * Applies corner smoothing and face visibility optimization if enabled.
     */
    private void fillColumn(
            LayerChunkData chunkData,
            int worldX,
            int worldZ,
            int level,
            int lowestSiblingLevel,
            WFlat.MaterialDefinition columnDef,
            WFlat flat,
            boolean smoothCorners,
            Map<String, WBlockType> blockTypeCache,
            WorldId wid,
            int localX,
            int localZ,
            Map<String, String[]> extraBlocksCache,
            WaterSlope waterSlope) {
        // Get extra blocks for this column
        String[] extraBlocks = extraBlocksCache.getOrDefault(localX + "/" + localZ, NO_EXTRA_BLOCKS);

        // Fill from level down to lowestSiblingLevel (or level if lower than all siblings)
        // do not start at level, start at 255 - there could be extra blocks above
        int lowestY = Math.min(lowestSiblingLevel, level);
        for (int y = 255; y >= lowestY; y--) {
            // Get block definition for this Y level
            String blockDefString = columnDef.getBlockAt(flat, level, y, extraBlocks);

            if (Strings.isBlank(blockDefString)) {
                // Air block, skip
                continue;
            }

            if ("core:water".equals(blockDefString)
                    || "w:5000".equals(blockDefString)
                    || "n:o".equals(blockDefString)) {
                if (y != flat.getSeaLevel()) {
                    if (y < flat.getSeaLevel()) {
                        log.warn(
                                "Skip ocean block below sea level at ({},{},{}) with definition: {}",
                                worldX,
                                y,
                                worldZ,
                                blockDefString);
                        continue;
                    }
                    log.warn(
                            "Switch ocean to water block at ({},{},{}) with definition: {}",
                            worldX,
                            y,
                            worldZ,
                            blockDefString);
                    blockDefString = "n:w";
                } else {
                    blockDefString = "n:o";
                }
            } else if ("n:w".equals(blockDefString) && y < flat.getSeaLevel()) {
                log.warn(
                        "Skip water block below sea level at ({},{},{}) with definition: {}",
                        worldX,
                        y,
                        worldZ,
                        blockDefString);
                continue;
            }

            // Create block with position
            Block block = Block.builder()
                    .position(Vector3Int.builder().x(worldX).y(y).z(worldZ).build())
                    .build();

            // Parse and apply block definition
            Optional<BlockDef> blockDefOpt = BlockDef.of(blockDefString);
            if (blockDefOpt.isEmpty()) {
                log.warn("Invalid block definition: {} at ({},{},{})", blockDefString, worldX, y, worldZ);
                continue;
            }
            blockDefOpt.get().fillBlock(block);

            // Apply block optimizations (corner smoothing and/or face visibility) if enabled
            if ((smoothCorners) && y <= level) {
                applyBlockOptimizations(
                        block,
                        flat,
                        localX,
                        localZ,
                        level,
                        y,
                        blockTypeCache,
                        wid,
                        smoothCorners,
                        columnDef,
                        extraBlocksCache);
            }

            if (smoothCorners && y == level && block.getOffsets() != null) {
                waterSlope.keepBedCovered(block.getOffsets(), localX, localZ, level);
            }
            if (smoothCorners && FlatWater.isFreshWater(block.getBlockTypeId())) {
                block.setOffsets(waterSlope.findOffsets(localX, y, localZ).orElse(null));
            }

            // Determine groupId based on position and block type
            String groupId = null;

            // Check if this is an extraBlock
            boolean isExtra = columnDef.isExtraBlock(flat, level, y, extraBlocks);
            if (isExtra) {
                // ExtraBlock: lookup groupId with x/y/z
                groupId = flat.getGroup(localX, y, localZ);
            } else if (y == level) {
                // Top block (y == level): lookup groupId with x/z
                groupId = flat.getGroup(localX, localZ);
            }
            // Otherwise: groupId remains null

            // Wrap in LayerBlock and add to chunk
            LayerBlock layerBlock =
                    LayerBlock.builder().block(block).group(groupId).build();

            chunkData.getBlocks().add(layerBlock);
        }
        //        if (!hasGround) { // paranoid check !!!
        //            log.warn("No GROUND blocks found for column at ({},{}) with level {} and lowestSiblingLevel {},
        // create default block",
        //                    worldX, worldZ, level, lowestSiblingLevel);
        //            // Create block with position
        //            Block block = Block.builder()
        //                    .position(Vector3Int.builder()
        //                            .x(worldX)
        //                            .y(flat.getSeaLevel()-10)
        //                            .z(worldZ)
        //                            .build())
        //                    .blockTypeId("n:s")
        //                    .build();
        //            // Wrap in LayerBlock and add to chunk
        //            LayerBlock layerBlock = LayerBlock.builder()
        //                    .block(block)
        //                    .build();
        //            chunkData.getBlocks().add(layerBlock);
        //        }
    }

    /**
     * Apply block optimizations: corner smoothing and/or face visibility.
     * Only applies to GROUND type blocks with modifier 0 and shape 1 (CUBE).
     * - Corner smoothing: Adjusts Y offsets of 4 top corners based on neighbor heights
     * - Face visibility: Sets faceVisibility to hide non-visible block faces
     */
    private void applyBlockOptimizations(
            Block block,
            WFlat flat,
            int localX,
            int localZ,
            int level,
            int y,
            Map<String, WBlockType> blockTypeCache,
            WorldId wid,
            boolean smoothCorners,
            WFlat.MaterialDefinition materialDef,
            Map<String, String[]> extraBlocksCache) {
        if (block == null || block.getBlockTypeId() == null || wid == null) {
            return; // No optimization, export block
        }

        // Get or cache block type
        String blockTypeId = block.getBlockTypeId();
        WBlockType blockType = blockTypeCache.computeIfAbsent(
                blockTypeId, id -> blockTypeService.findByBlockId(wid, id).orElse(null));

        if (blockType == null || blockType.getPublicData() == null) {
            return; // Not optimizable, export block
        }

        var publicData = blockType.getPublicData();

        // Check if GROUND type
        if (publicData.getType() != BlockTypeType.GROUND) {
            return; // Not GROUND, export block
        }

        // Check if modifier (status) is 0 or null
        String status = block.getStatus();
        if (!BlockUtil.isStatusDefault(status)) {
            return; // Modified block, skip corner smoothing
        }

        // Check if shape is CUBE (shape 1)
        // Shape is stored in modifiers map, get default modifier
        if (publicData.getModifiers() == null) {
            return; // No modifiers, export block
        }
        var modifier0 = publicData.getModifiers().get(BlockUtil.DEFAULT_STATUS);
        if (modifier0 == null
                || modifier0.getVisibility() == null
                || modifier0.getVisibility().getShape() == null
                || modifier0.getVisibility().getShape() != 1) {
            return; // Not CUBE, export block
        }

        // Get current level
        int myLevel = flat.getLevel(localX, localZ);

        // === CORNER SMOOTHING (only for y == level) ===
        // Block offsets array: 24 floats = 8 corners × 3 (X, Y, Z)
        //
        // 3D engine corner layout (index → corner → world direction):
        //   Bottom:
        //     0- 2: bottom front left  (SW)  -X, -Z
        //     3- 5: bottom front right (SE)  +X, -Z
        //     6- 8: bottom back left   (NW)  -X, +Z
        //     9-11: bottom back right  (NE)  +X, +Z
        //   Top:
        //    12-14: top front left     (SW)  -X, -Z
        //    15-17: top front right    (SE)  +X, -Z
        //    18-20: top back left      (NW)  -X, +Z
        //    21-23: top back right     (NE)  +X, +Z
        //
        // Each triplet: [X, Y, Z] offset. Only Y (index 1,4,7,10,13,16,19,22) is used here.
        //
        // IMPORTANT: The 3D engine mirrors the back corners (NW/NE) relative to
        // the flat neighbor calculation. The NW array position receives the NE offset
        // and vice versa.
        if (smoothCorners && y == level) {

            List<Float> offsets = new ArrayList<>(24);
            for (int i = 0; i < 24; i++) {
                offsets.add(0.0f);
            }

            // Calculate corner Y offsets from neighbor height differences
            // Top Front Left (SW) - neighbors: West(-X,0), South(0,-Z), SW(-X,-Z)
            float swOffset = calculateCornerOffset(
                    flat, localX, localZ, myLevel, -1, 0, 0, -1, -1, -1, materialDef, extraBlocksCache);

            // Top Front Right (SE) - neighbors: East(+X,0), South(0,-Z), SE(+X,-Z)
            float seOffset = calculateCornerOffset(
                    flat, localX, localZ, myLevel, 1, 0, 0, -1, 1, -1, materialDef, extraBlocksCache);

            // Top Back Left (NW) - neighbors: West(-X,0), North(0,+Z), NW(-X,+Z)
            float nwOffset = calculateCornerOffset(
                    flat, localX, localZ, myLevel, -1, 0, 0, 1, -1, 1, materialDef, extraBlocksCache);

            // Top Back Right (NE) - neighbors: East(+X,0), North(0,+Z), NE(+X,+Z)
            float neOffset = calculateCornerOffset(
                    flat, localX, localZ, myLevel, 1, 0, 0, 1, 1, 1, materialDef, extraBlocksCache);

            // Assign Y offsets (NW/NE swapped to match 3D engine back-corner mirroring)
            offsets.set(13, swOffset); // top front left  Y (SW)
            offsets.set(16, seOffset); // top front right Y (SE)
            offsets.set(19, neOffset); // top back left   Y (NW position ← NE offset)
            offsets.set(22, nwOffset); // top back right  Y (NE position ← NW offset)

            // Set offsets on block
            block.setOffsets(offsets);

            log.trace(
                    "Applied corner smoothing to block at ({},{}) with offsets SW:{}, SE:{}, NW:{}, NE:{}",
                    localX,
                    localZ,
                    swOffset,
                    seOffset,
                    nwOffset,
                    neOffset);
        }
    }

    /**
     * Calculate Y offset for a corner based on three neighbor heights (2 orthogonal + 1 diagonal).
     * Uses the MaterialDefinition's higherOffsets and lowerOffsets parameters.
     *
     * Rules (in priority order):
     * 1. Mixed (at least one higher AND at least one lower) → 0.0
     * 2. All 3 neighbors at least 2 levels higher → higherOffsets.twoEdge
     * 3. All 3 neighbors at least 2 levels lower → lowerOffsets.twoEdge
     * 4. All 3 neighbors exactly 1 level higher → higherOffsets.oneEdge
     * 5. All 3 neighbors exactly 1 level lower → lowerOffsets.oneEdge
     * 6. At least one higher (and none lower) → higherOffsets.one or higherOffsets.two (based on minimum difference)
     * 7. At least one lower (and none higher) → lowerOffsets.one or lowerOffsets.two (based on maximum difference)
     * 8. All same → 0.0
     *
     * If any neighbor material is NOT_SET or OUT_OF_BOUND, we cannot determine offsets reliably, return 0.0
     * If any neighbor is NOT_SET, we cannot determine offsets reliably, return 0.0
     *
     * @param flat The flat terrain data
     * @param localX Current column X
     * @param localZ Current column Z
     * @param myLevel Current column level
     * @param dx1 X offset for first neighbor
     * @param dz1 Z offset for first neighbor
     * @param dx2 X offset for second neighbor
     * @param dz2 Z offset for second neighbor
     * @param dx3 X offset for third neighbor (diagonal)
     * @param dz3 Z offset for third neighbor (diagonal)
     * @param materialDef Material definition with offset parameters
     * @param extraBlocksCache Pre-built cache of extraBlocks by column
     * @return Y offset value
     */
    private float calculateCornerOffset(
            WFlat flat,
            int localX,
            int localZ,
            int myLevel,
            int dx1,
            int dz1,
            int dx2,
            int dz2,
            int dx3,
            int dz3,
            WFlat.MaterialDefinition materialDef,
            Map<String, String[]> extraBlocksCache) {
        // Get offset definitions (use defaults if null)
        WFlat.OffsetDefinition higherOffsets = materialDef != null ? materialDef.getHigherOffsets() : null;
        WFlat.OffsetDefinition lowerOffsets = materialDef != null ? materialDef.getLowerOffsets() : null;

        if (higherOffsets == null) {
            higherOffsets = new WFlat.OffsetDefinition(0.2, 0.8, 0.4, 1.0);
        }
        if (lowerOffsets == null) {
            lowerOffsets = new WFlat.OffsetDefinition(-0.1, -0.2, -0.3, -0.4);
        }

        // Get effective neighbor levels (including extraBlocks)
        int neighbor1Level = getEffectiveNeighborLevel(flat, localX + dx1, localZ + dz1, myLevel, extraBlocksCache);
        int neighbor2Level = getEffectiveNeighborLevel(flat, localX + dx2, localZ + dz2, myLevel, extraBlocksCache);
        int neighbor3Level = getEffectiveNeighborLevel(flat, localX + dx3, localZ + dz3, myLevel, extraBlocksCache);

        int neighbor1Material = flat.getColumnRobust(localX + dx1, localZ + dz1);
        int neighbor2Material = flat.getColumnRobust(localX + dx2, localZ + dz2);
        int neighbor3Material = flat.getColumnRobust(localX + dx3, localZ + dz3);

        boolean oneNotSetMaterial = neighbor1Material == WFlat.MATERIAL_NOT_SET
                || neighbor2Material == WFlat.MATERIAL_NOT_SET
                || neighbor3Material == WFlat.MATERIAL_NOT_SET
                || neighbor1Material == WFlat.MATERIAL_NOT_SET_MUTABLE
                || neighbor2Material == WFlat.MATERIAL_NOT_SET_MUTABLE
                || neighbor3Material == WFlat.MATERIAL_NOT_SET_MUTABLE
                || neighbor1Material == WFlat.MATERIAL_OUT_OF_BOUND
                || neighbor2Material == WFlat.MATERIAL_OUT_OF_BOUND
                || neighbor3Material == WFlat.MATERIAL_OUT_OF_BOUND;

        if (oneNotSetMaterial) {
            // If any neighbor material is NOT_SET or OUT_OF_BOUND, we cannot determine offsets reliably, return 0.0
            return 0.0f;
        }

        boolean oneNotSet = neighbor1Level == WFlat.LEVEL_NOT_SET
                || neighbor2Level == WFlat.LEVEL_NOT_SET
                || neighbor3Level == WFlat.LEVEL_NOT_SET;
        if (oneNotSet) {
            // If any neighbor is NOT_SET, we cannot determine offsets reliably, return 0.0
            return 0.0f;
        }

        int diff1 = neighbor1Level - myLevel;
        int diff2 = neighbor2Level - myLevel;
        int diff3 = neighbor3Level - myLevel;

        boolean n1Lower = diff1 < 0;
        // boolean n1Same = diff1 == 0;
        boolean n1Higher = diff1 > 0;

        boolean n2Lower = diff2 < 0;
        // boolean n2Same = diff2 == 0;
        boolean n2Higher = diff2 > 0;

        boolean n3Lower = diff3 < 0;
        // boolean n3Same = diff3 == 0;
        boolean n3Higher = diff3 > 0;

        boolean anyHigher = n1Higher || n2Higher || n3Higher;
        boolean anyLower = n1Lower || n2Lower || n3Lower;

        // Mixed: at least one higher AND at least one lower → 0.0
        if (anyHigher && anyLower) {
            return 0.0f;
        }

        // All 3 at least 2 levels higher → higherOffsets.twoEdge
        if (diff1 >= 2 && diff2 >= 2 && diff3 >= 2) {
            return (float) higherOffsets.getTwoEdge();
        }

        // All 3 at least 2 levels lower → lowerOffsets.twoEdge
        if (diff1 <= -2 && diff2 <= -2 && diff3 <= -2) {
            return (float) lowerOffsets.getTwoEdge();
        }

        // All 3 exactly 1 level higher → higherOffsets.oneEdge
        if (diff1 == 1 && diff2 == 1 && diff3 == 1) {
            return (float) higherOffsets.getOneEdge();
        }

        // All 3 exactly 1 level lower → lowerOffsets.oneEdge
        if (diff1 == -1 && diff2 == -1 && diff3 == -1) {
            return (float) lowerOffsets.getOneEdge();
        }

        // At least one higher (and none lower)
        if (anyHigher && !anyLower) {
            // Count how many neighbors are actually higher
            int higherCount = (n1Higher ? 1 : 0) + (n2Higher ? 1 : 0) + (n3Higher ? 1 : 0);

            // If only 1 of 3 neighbors is higher, skip offset to avoid artifacts
            // on the other two faces where the neighbor is at the same level
            if (higherCount <= 1) {
                return 0.0f;
            }

            // Find the minimum positive difference
            int minHigherDiff = Integer.MAX_VALUE;
            if (diff1 > 0 && diff1 < minHigherDiff) minHigherDiff = diff1;
            if (diff2 > 0 && diff2 < minHigherDiff) minHigherDiff = diff2;
            if (diff3 > 0 && diff3 < minHigherDiff) minHigherDiff = diff3;

            if (minHigherDiff == 1) {
                return (float) higherOffsets.getOne();
            } else if (minHigherDiff >= 2) {
                return (float) higherOffsets.getTwo();
            }
        }

        // At least one lower (and none higher)
        if (anyLower && !anyHigher) {
            // Count how many neighbors are actually lower
            int lowerCount = (n1Lower ? 1 : 0) + (n2Lower ? 1 : 0) + (n3Lower ? 1 : 0);

            // If only 1 of 3 neighbors is lower, skip offset to avoid artifacts
            if (lowerCount <= 1) {
                return 0.0f;
            }

            // Find the maximum negative difference (closest to 0, i.e. least negative)
            int maxLowerDiff = Integer.MIN_VALUE;
            if (diff1 < 0 && diff1 > maxLowerDiff) maxLowerDiff = diff1;
            if (diff2 < 0 && diff2 > maxLowerDiff) maxLowerDiff = diff2;
            if (diff3 < 0 && diff3 > maxLowerDiff) maxLowerDiff = diff3;

            if (maxLowerDiff == -1) {
                return (float) lowerOffsets.getOne();
            } else if (maxLowerDiff <= -2) {
                return (float) lowerOffsets.getTwo();
            }
        }

        // All same → 0.0
        return 0.0f;
    }

    /**
     * Get effective neighbor level from flat, considering both base level and extraBlocks.
     * Only considers extraBlocks in the range of myLevel-1 to myLevel+1.
     * ExtraBlocks outside this range are not relevant for offset calculation.
     *
     * @param flat The flat terrain data
     * @param x Column X coordinate
     * @param z Column Z coordinate
     * @param myLevel Current block's level (used to determine relevant range)
     * @param extraBlocksCache Pre-built cache of extraBlocks by column
     * @return Effective highest level within relevant range (myLevel-1 to myLevel+1)
     */
    private int getEffectiveNeighborLevel(
            WFlat flat, int x, int z, int myLevel, Map<String, String[]> extraBlocksCache) {
        if (x < 0 || z < 0 || x >= flat.getSizeX() || z >= flat.getSizeZ()) {
            return myLevel;
        }

        var material = flat.getColumnRobust(x, z);
        if (material == WFlat.MATERIAL_NOT_SET
                || material == WFlat.MATERIAL_NOT_SET_MUTABLE
                || material == WFlat.MATERIAL_OUT_OF_BOUND) {
            return myLevel;
        }

        int baseLevel = flat.getLevel(x, z);

        // Get extraBlocks from cache
        String cacheKey = x + "/" + z;
        String[] extraBlocks = extraBlocksCache.get(cacheKey);
        if (extraBlocks == null) {
            return baseLevel;
        }

        // Find highest Y where an extraBlock is defined within the relevant range
        int highestRelevantY = baseLevel;
        int minY = Math.max(0, myLevel - 1);
        int maxY = Math.min(255, myLevel + 1);

        for (int y = maxY; y >= minY; y--) {
            if (extraBlocks[y] != null && y > highestRelevantY) {
                highestRelevantY = y;
            }
        }

        return highestRelevantY;
    }

    /**
     * Build a cache of extraBlocks grouped by column (x:z).
     * Pre-processes the flat's extraBlocks HashMap to avoid repeated iteration.
     *
     * @param flat The flat terrain data
     * @return Map with key "x/z" and value String[] indexed by Y coordinate
     */
    private Map<String, String[]> buildExtraBlocksCache(WFlat flat) {
        Map<String, String[]> cache = new HashMap<>();
        Map<String, String> extraBlocks = flat.getExtraBlocks();

        if (extraBlocks == null || extraBlocks.isEmpty()) {
            return cache;
        }

        // Iterate through all extraBlocks and group by column
        for (Map.Entry<String, String> entry : extraBlocks.entrySet()) {
            String key = entry.getKey(); // Format - local coordinates with slash: "x/z/y"
            String blockId = entry.getValue();

            // Parse key
            String[] parts = key.split("/");
            if (parts.length != 3) {
                log.warn("Invalid extraBlock key format: {}", key);
                continue;
            }

            try {
                int x = Integer.parseInt(parts[0]);
                int z = Integer.parseInt(parts[1]);
                int y = Integer.parseInt(parts[2]);

                if (y < 0 || y > 255) {
                    log.warn("Invalid Y coordinate in extraBlock key: {}", key);
                    continue;
                }

                // Create cache entry for this column
                String columnKey = x + "/" + z;
                String[] columnExtraBlocks = cache.computeIfAbsent(columnKey, k -> new String[256]);
                columnExtraBlocks[y] = blockId;

            } catch (NumberFormatException e) {
                log.warn("Failed to parse extraBlock key: {}", key, e);
            }
        }

        log.debug("Built extraBlocks cache with {} columns", cache.size());
        return cache;
    }
}
