package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.shared.types.WorldId;
import java.lang.ref.SoftReference;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Service for accessing terrain data (chunk blocks) for entity positioning.
 * Provides ground height lookup and block queries for terrain-aware movement.
 * Uses ChunksCache internally so repeated lookups in the same chunk area are fast.
 *
 * Enabled via property nimbus.services.terrain=true (e.g. in world-life).
 */
@Service
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(value = "nimbus.services.terrain", havingValue = "true", matchIfMissing = false)
public class TerrainService {

    /** Blocks of water that are needed to swim, in less of it the back would be above the surface. */
    public static final int MIN_SWIM_DEPTH = 2;

    private final WChunkService chunkService;
    private final WWorldService worldService;

    private record WorldEpoch(String baseWorldId, int epoch) {}

    /** One cache per world and epoch, instances in the same epoch have the same ground. */
    private final Map<WorldEpoch, SoftReference<ChunksCache>> cacheMap = new ConcurrentHashMap<>();

    /**
     * Get or create a ChunksCache for an epoch of the world.
     * Uses SoftReferences so caches can be GC'd under memory pressure.
     */
    public ChunksCache getChunksCache(WorldId worldId, int epoch) {
        WorldEpoch key = new WorldEpoch(worldId.toBaseWorldId().getId(), epoch);
        SoftReference<ChunksCache> ref = cacheMap.get(key);
        if (ref != null) {
            ChunksCache cached = ref.get();
            if (cached != null) {
                return cached;
            }
            cacheMap.remove(key);
        }

        ChunksCache chunksCache = ChunksCache.builder()
                .chunkService(chunkService)
                .worldService(worldService)
                .worldId(worldId)
                .epoch(epoch)
                .build();
        cacheMap.put(key, new SoftReference<>(chunksCache));
        return chunksCache;
    }

    /** The chunk was rendered again, so its ground may have another height in any of the epochs. */
    public void forgetChunk(WorldId worldId, String chunkKey) {
        String baseWorldId = worldId.toBaseWorldId().getId();
        cacheMap.forEach((key, reference) -> {
            ChunksCache cached = reference.get();
            if (cached != null && key.baseWorldId().equals(baseWorldId)) {
                cached.remove(chunkKey);
            }
        });
    }

    /**
     * Get ground height at world position (x, z).
     * First tries to use HeightData if available, otherwise searches downward.
     *
     * @param worldId World identifier
     * @param x X coordinate (world space)
     * @param z Z coordinate (world space)
     * @param startY Starting Y coordinate for downward search
     * @param canWalkOnWater If true, allows walking on water. If false, skips positions with water.
     * @param epoch Current world epoch
     * @return Y coordinate of ground surface (top of highest solid block), or 64 if not found
     */
    public int getGroundHeight(WorldId worldId, int x, int z, int startY, boolean canWalkOnWater, int epoch) {
        try {
            ChunksCache cache = getChunksCache(worldId, epoch);
            ChunkData chunkData = cache.getChunkData(x, z);

            if (chunkData == null) {
                log.trace("Chunk not found for ground height lookup: world={}, pos=({}, {})", worldId, x, z);
                return 64; // Default ground level
            }

            // Try to use HeightData first (if available) for better performance
            if (chunkData.getHeightData() != null) {
                var heightDataDto = cache.getHeightDataAt(x, z);
                if (heightDataDto != null) {
                    // Check if there's water at this position
                    if (heightDataDto.hasWater() && !canWalkOnWater) {
                        log.trace(
                                "Skipping position with water: ({}, {}), waterLevel={}",
                                x,
                                z,
                                heightDataDto.waterLevel());
                        return -1; // Indicate invalid position (has water)
                    }

                    // Return ground level from height data (already calculated)
                    int groundLevel = heightDataDto.groundLevel();
                    if (groundLevel >= 0) {
                        log.trace("Ground height from heightData at ({}, {}): y={}", x, z, groundLevel + 1);
                        return groundLevel + 1; // +1 to stand on top of block
                    }
                }
            }

            // Search downward from startY to find highest solid block
            for (int y = startY; y >= 0; y--) {
                Optional<Block> blockOpt = getBlockAt(chunkData, x, y, z);

                if (blockOpt.isPresent()) {
                    Block block = blockOpt.get();
                    String blockTypeId = block.getBlockTypeId();

                    if (isSolidBlock(blockTypeId)) {
                        log.trace("Ground height found at ({}, {}, {}): y={}", x, y, z, y + 1);
                        return y + 1;
                    }
                }
            }

            log.trace("No solid block found at ({}, {}), using default ground level", x, z);
            return 64;

        } catch (Exception e) {
            log.error("Error getting ground height at ({}, {})", x, z, e);
            return 64; // Fallback to default
        }
    }

    /**
     * Get block at specific world coordinates.
     */
    private Optional<Block> getBlockAt(ChunkData chunkData, int worldX, int worldY, int worldZ) {
        if (chunkData.getBlocks() == null) {
            return Optional.empty();
        }

        for (Block block : chunkData.getBlocks()) {
            if (block.getPosition() == null) continue;

            var pos = block.getPosition();
            if (pos.getX() == worldX && pos.getY() == worldY && pos.getZ() == worldZ) {
                return Optional.of(block);
            }
        }

        return Optional.empty();
    }

    /**
     * Check if block type ID represents a solid block.
     */
    public boolean isSolidBlock(String blockTypeId) {
        return blockTypeId != null && !"0".equals(blockTypeId) && !blockTypeId.isBlank();
    }

    /**
     * Check if position is valid (within world bounds).
     */
    public boolean isValidHeight(int y) {
        return y >= 0 && y <= 255;
    }

    /**
     * Get water position at world position (x, z).
     * Returns a valid Y position for water-based entities (fish, etc.).
     *
     * @param worldId World identifier
     * @param x X coordinate (world space)
     * @param z Z coordinate (world space)
     * @param epoch Current world epoch
     * @return Y coordinate within water bounds, or -1 if there is not enough water to swim
     */
    public int getWaterPosition(WorldId worldId, int x, int z, int epoch) {
        try {
            ChunksCache cache = getChunksCache(worldId, epoch);
            var heightDataDto = cache.getHeightDataAt(x, z);

            if (heightDataDto != null && heightDataDto.hasWater()) {
                int groundLevel = heightDataDto.groundLevel();
                int waterLevel = heightDataDto.waterLevel();

                if (waterLevel - groundLevel < MIN_SWIM_DEPTH) {
                    log.trace("Water is too shallow at position ({}, {})", x, z);
                    return -1;
                }
                int waterY = (groundLevel + waterLevel) / 2;
                log.trace(
                        "Water position at ({}, {}): y={} (ground={}, water={})",
                        x,
                        z,
                        waterY,
                        groundLevel,
                        waterLevel);
                return waterY;
            }

            log.trace("No water at position ({}, {})", x, z);
            return -1;

        } catch (Exception e) {
            log.error("Error getting water position at ({}, {})", x, z, e);
            return -1;
        }
    }
}
