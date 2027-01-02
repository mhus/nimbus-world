package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.edit.BlockUpdateService;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for managing WEditCache entities.
 * Provides business logic for edit cache operations including creation, retrieval, and cleanup.
 *
 * Important: Since no lock is used on the table, duplicate entries may occur.
 * All find methods handle this by returning the first entry and deleting duplicates.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WEditCacheService {

    private static final int DELETE_BATCH = 5000;

    private final WEditCacheRepository repository;
    private final BlockUpdateService blockUpdateService;
    private final MongoTemplate mongoTemplate;

    /**
     * Find specific cached block by world, layer, model, and coordinates.
     * Uses unique index for exact lookup.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param modelName Model name (null for GROUND layers)
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return Cached block if found, empty otherwise
     */
    @Transactional(readOnly = true)
    public Optional<WEditCache> findByCoordinates(
            String worldId, String layerDataId, String modelName, int x, int y, int z) {
        List<WEditCache> results = repository.findByWorldIdAndLayerDataIdAndModelNameAndXAndYAndZ(
                worldId, layerDataId, modelName, x, y, z);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    /**
     * Find cached blocks by world, layer, and coordinates (all modelNames).
     * May return multiple blocks if different models exist at the same position.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return First cached block if found, empty otherwise
     */
    @Transactional
    public Optional<WEditCache> findByCoordinates(String worldId, String layerDataId, int x, int y, int z) {
        List<WEditCache> results = repository.findByWorldIdAndLayerDataIdAndXAndYAndZ(worldId, layerDataId, x, y, z);
        return cleanupDuplicates(
                results, "worldId={}, layerDataId={}, x={}, y={}, z={}", worldId, layerDataId, x, y, z);
    }

    /**
     * Find all cached blocks for a specific world and chunk.
     * Removes duplicates for each unique coordinate within the chunk.
     *
     * @param worldId World identifier
     * @param chunk Chunk identifier
     * @return List of cached blocks (no duplicates)
     */
    @Transactional
    public List<WEditCache> findByWorldIdAndChunk(String worldId, String chunk) {
        List<WEditCache> results = repository.findByWorldIdAndChunk(worldId, chunk);
        log.debug("Found {} cached blocks for worldId={}, chunk={}", results.size(), worldId, chunk);
        return results;
    }

    /**
     * Find all cached blocks for a specific world and layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return List of cached blocks
     */
    @Transactional(readOnly = true)
    public List<WEditCache> findByWorldIdAndLayerDataId(String worldId, String layerDataId) {
        return repository.findByWorldIdAndLayerDataId(worldId, layerDataId);
    }

    /**
     * Find all cached blocks for a specific world, layer and chunk.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param chunk Chunk identifier
     * @return List of cached blocks
     */
    @Transactional(readOnly = true)
    public List<WEditCache> findByWorldIdAndLayerDataIdAndChunk(String worldId, String layerDataId, String chunk) {
        return repository.findByWorldIdAndLayerDataIdAndChunk(worldId, layerDataId, chunk);
    }

    public void doSetAndSendBlock(WWorld world, String layerDataId, String modelName, Block block, String group) {

        setBlock(world, layerDataId, modelName, block, group);

        // Set source field for block update
        String source = layerDataId + ":" + (modelName == null ? "" : modelName);
        block.setSource(source);

        // Send block update to client with source parameter
        boolean sent = blockUpdateService.sendBlockUpdateWithSource(world.getWorldId(), "", block, source, null);
        if (!sent) {
            log.warn("Failed to send block update to clients: position={}", block.getPosition());
        }
    }

    /**
     * Set or replace many blocks of one model and show them to the editors.
     *
     * @param world World instance of the editors
     * @param blocks Blocks at their world position, each position only once
     */
    @Transactional
    public void setAndSendBlocks(WWorld world, String layerDataId, String modelName, Collection<LayerBlock> blocks) {
        requireInstance(world);
        Map<Vector3Int, WEditCache> existing = new HashMap<>();
        repository.findByWorldIdAndLayerDataId(world.getWorldId(), layerDataId).stream()
                .filter(cache -> Objects.equals(modelName, cache.getModelName()))
                .forEach(cache -> existing.put(cache.getBlock().getBlock().getPosition(), cache));

        String source = layerDataId + ":" + (modelName == null ? "" : modelName);
        List<WEditCache> added = new ArrayList<>();
        List<WEditCache> changed = new ArrayList<>();
        for (LayerBlock block : blocks) {
            Vector3Int position = block.getBlock().getPosition();
            block.getBlock().setSource(source);
            WEditCache cache = existing.get(position);
            if (cache == null) {
                cache = WEditCache.builder()
                        .worldId(world.getWorldId())
                        .layerDataId(layerDataId)
                        .modelName(modelName)
                        .x(position.getX())
                        .y(position.getY())
                        .z(position.getZ())
                        .chunk(world.getChunkKey(position.getX(), position.getZ()))
                        .build();
                cache.touchCreate();
                added.add(cache);
            } else {
                cache.touchUpdate();
                changed.add(cache);
            }
            cache.setBlock(block);
        }
        // Written at once, others are written one by one
        repository.insert(added);
        repository.saveAll(changed);
        blockUpdateService.sendBlockUpdates(
                world, blocks.stream().map(LayerBlock::getBlock).toList(), source);
    }

    /**
     * Give the cached blocks of one model another model name and tell it the editors.
     *
     * @return number of changed blocks
     */
    @Transactional
    public int renameModel(WWorld world, String layerDataId, String modelName, String newName) {
        requireInstance(world);
        List<WEditCache> entries = repository.findByWorldIdAndLayerDataId(world.getWorldId(), layerDataId).stream()
                .filter(cache -> Objects.equals(modelName, cache.getModelName()))
                .toList();
        if (entries.isEmpty()) {
            return 0;
        }
        reassign(world, entries, layerDataId, newName);
        return entries.size();
    }

    /**
     * Give all cached blocks of a layer to another one and tell it the editors.
     *
     * @return number of changed blocks
     */
    @Transactional
    public int moveToLayer(WWorld world, String layerDataId, String newLayerDataId) {
        requireInstance(world);
        List<WEditCache> entries = repository.findByWorldIdAndLayerDataId(world.getWorldId(), layerDataId);
        // A map with groupingBy does not take the blocks without a model
        Map<String, List<WEditCache>> byModel = new HashMap<>();
        entries.forEach(cache -> byModel.computeIfAbsent(cache.getModelName(), name -> new ArrayList<>())
                .add(cache));
        byModel.forEach((modelName, blocks) -> reassign(world, blocks, newLayerDataId, modelName));
        return entries.size();
    }

    private void reassign(WWorld world, List<WEditCache> entries, String layerDataId, String modelName) {
        String source = layerDataId + ":" + (modelName == null ? "" : modelName);
        for (WEditCache cache : entries) {
            cache.setLayerDataId(layerDataId);
            cache.setModelName(modelName);
            cache.getBlock().getBlock().setSource(source);
            cache.touchUpdate();
        }
        repository.saveAll(entries);
        blockUpdateService.sendBlockUpdates(
                world,
                entries.stream().map(cache -> cache.getBlock().getBlock()).toList(),
                source);
    }

    /**
     * Delete cached blocks of one model.
     *
     * @param modelName null for GROUND layers
     * @return the deleted ones
     */
    @Transactional
    public List<WEditCache> deleteBlocks(
            String worldId, String layerDataId, String modelName, Set<Vector3Int> positions) {
        List<WEditCache> entries = findBlocks(worldId, layerDataId, modelName, positions);
        deleteEntries(entries);
        return entries;
    }

    @Transactional
    public void deleteEntries(List<WEditCache> entries) {
        List<String> ids = entries.stream().map(WEditCache::getId).toList();
        for (int from = 0; from < ids.size(); from += DELETE_BATCH) {
            repository.deleteByIdIn(ids.subList(from, Math.min(ids.size(), from + DELETE_BATCH)));
        }
    }

    /**
     * Cached blocks of one model at some positions.
     *
     * @param modelName null for GROUND layers
     */
    @Transactional(readOnly = true)
    public List<WEditCache> findBlocks(
            String worldId, String layerDataId, String modelName, Set<Vector3Int> positions) {
        return repository.findByWorldIdAndLayerDataId(worldId, layerDataId).stream()
                .filter(cache -> Objects.equals(modelName, cache.getModelName()))
                .filter(cache -> positions.contains(cache.getBlock().getBlock().getPosition()))
                .toList();
    }

    /** The edit cache belongs to an instance, never to the base world. */
    private static void requireInstance(WWorld world) {
        if (!WorldId.unchecked(world.getWorldId()).isInstance()) {
            throw new IllegalArgumentException(
                    "WEditCache requires instance worldId, got base worldId: " + world.getWorldId());
        }
    }

    public WEditCache setBlock(WWorld world, String layerDataId, String modelName, Block block, String group) {
        LayerBlock layerBlock = LayerBlock.builder().block(block).group(group).build();
        return setBlock(world, layerDataId, modelName, layerBlock);
    }
    /**
     * Set or update a block in the edit cache.
     * Uses unique index on (worldId, layerDataId, modelName, x, y, z) to prevent duplicates.
     * Checks if entry exists and updates it, or creates a new one.
     *
     * @param world World Object
     * @param layerDataId Layer data identifier
     * @param modelName Model name (null for GROUND layers)
     * @param block Block data
     * @return Saved cache entry
     */
    @Transactional
    public WEditCache setBlock(WWorld world, String layerDataId, String modelName, LayerBlock block) {
        requireInstance(world);

        var x = block.getBlock().getPosition().getX();
        var y = block.getBlock().getPosition().getY();
        var z = block.getBlock().getPosition().getZ();
        var chunk = world.getChunkKey(x, z);

        // Find existing entry using all unique index fields including modelName
        List<WEditCache> existing = repository.findByWorldIdAndLayerDataIdAndModelNameAndXAndYAndZ(
                world.getWorldId(), layerDataId, modelName, x, y, z);

        WEditCache cache;
        if (existing.isEmpty()) {
            // Create new entry
            cache = WEditCache.builder()
                    .worldId(world.getWorldId())
                    .layerDataId(layerDataId)
                    .modelName(modelName)
                    .x(x)
                    .y(y)
                    .z(z)
                    .chunk(chunk)
                    .block(block)
                    .build();
            cache.touchCreate();
            log.debug(
                    "Creating new cache entry: worldId={}, layerDataId={}, modelName={}, x={}, y={}, z={}, chunk={}",
                    world.getWorldId(),
                    layerDataId,
                    modelName,
                    x,
                    y,
                    z,
                    chunk);
        } else {
            // Update existing entry (unique index guarantees only one result)
            cache = existing.get(0);
            cache.setBlock(block);
            cache.setChunk(chunk); // Update chunk in case it changed
            cache.touchUpdate();
            log.debug(
                    "Updating existing cache entry: id={}, worldId={}, layerDataId={}, modelName={}, x={}, y={}, z={}, chunk={}",
                    cache.getId(),
                    world.getWorldId(),
                    layerDataId,
                    modelName,
                    x,
                    y,
                    z,
                    chunk);
        }

        return repository.save(cache);
    }

    /**
     * Delete a specific cached block by coordinates and modelName.
     * Uses unique index to find exact block.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param modelName Model name (null for GROUND layers)
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return true if block was deleted
     */
    @Transactional
    public boolean deleteBlock(String worldId, String layerDataId, String modelName, int x, int y, int z) {
        List<WEditCache> existing = repository.findByWorldIdAndLayerDataIdAndModelNameAndXAndYAndZ(
                worldId, layerDataId, modelName, x, y, z);
        if (!existing.isEmpty()) {
            repository.delete(existing.get(0)); // Unique index guarantees only one result
            log.debug(
                    "Deleted cache entry for worldId={}, layerDataId={}, modelName={}, x={}, y={}, z={}",
                    worldId,
                    layerDataId,
                    modelName,
                    x,
                    y,
                    z);
            return true;
        }
        return false;
    }

    /**
     * Delete all cached blocks at the given coordinates (all modelNames).
     * Used when you want to delete all blocks at a position regardless of model.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return true if at least one block was deleted
     */
    @Transactional
    public boolean deleteBlock(String worldId, String layerDataId, int x, int y, int z) {
        List<WEditCache> existing = repository.findByWorldIdAndLayerDataIdAndXAndYAndZ(worldId, layerDataId, x, y, z);
        if (!existing.isEmpty()) {
            existing.forEach(repository::delete);
            log.debug(
                    "Deleted {} cache entries for worldId={}, layerDataId={}, x={}, y={}, z={}",
                    existing.size(),
                    worldId,
                    layerDataId,
                    x,
                    y,
                    z);
            return true;
        }
        return false;
    }

    /**
     * Delete a specific cached block and send update to clients.
     * Uses unique index to delete exact block by modelName.
     *
     * @param world World object
     * @param layerDataId Layer data identifier
     * @param modelName Model name (null for GROUND layers)
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return true if block was deleted
     */
    public boolean doDeleteAndSendBlock(WWorld world, String layerDataId, String modelName, int x, int y, int z) {
        boolean deleted = deleteBlock(world.getWorldId(), layerDataId, modelName, x, y, z);
        if (deleted) {
            // Send block update to clients indicating deletion (null block)
            String source = layerDataId + ":" + (modelName == null ? "delete" : modelName + ":delete");
            boolean sent = blockUpdateService.sendBlockUpdateWithSource(
                    world.getWorldId(), "", BlockUtil.createAirBlock(x, y, z), source, null);
            if (!sent) {
                log.warn("Failed to send block deletion update to clients: position=({}, {}, {})", x, y, z);
            }
        }
        return deleted;
    }

    /**
     * Delete all cached blocks at position and send update to clients.
     * Deletes all blocks at the position regardless of modelName.
     *
     * @param world World object
     * @param layerDataId Layer data identifier
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return true if at least one block was deleted
     */
    public boolean doDeleteAndSendBlock(WWorld world, String layerDataId, int x, int y, int z) {
        boolean deleted = deleteBlock(world.getWorldId(), layerDataId, x, y, z);
        if (deleted) {
            // Send block update to clients indicating deletion (null block)
            boolean sent = blockUpdateService.sendBlockUpdateWithSource(
                    world.getWorldId(), "", BlockUtil.createAirBlock(x, y, z), layerDataId + ":delete", null);
            if (!sent) {
                log.warn("Failed to send block deletion update to clients: position=({}, {}, {})", x, y, z);
            }
        }
        return deleted;
    }

    /**
     * Delete all cached blocks for a specific world and layer.
     * Used when discarding changes or committing to layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return Number of deleted entries
     */
    @Transactional
    public long deleteByWorldIdAndLayerDataId(String worldId, String layerDataId) {
        long count = repository.countByWorldIdAndLayerDataId(worldId, layerDataId);
        repository.deleteByWorldIdAndLayerDataId(worldId, layerDataId);
        log.info("Deleted {} cache entries for worldId={}, layerDataId={}", count, worldId, layerDataId);
        return count;
    }

    /**
     * Delete the cached blocks of one model.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param modelName Model name
     * @return Number of deleted entries
     */
    @Transactional
    public long deleteByWorldIdAndLayerDataIdAndModelName(String worldId, String layerDataId, String modelName) {
        return repository.deleteByWorldIdAndLayerDataIdAndModelName(worldId, layerDataId, modelName);
    }

    /**
     * Count cached blocks for a specific world and layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return Number of cached blocks
     */
    @Transactional(readOnly = true)
    public long countByWorldIdAndLayerDataId(String worldId, String layerDataId) {
        return repository.countByWorldIdAndLayerDataId(worldId, layerDataId);
    }

    /**
     * Helper method to clean up duplicate entries.
     * Returns the first entry if exists, deletes the rest.
     */
    private Optional<WEditCache> cleanupDuplicates(List<WEditCache> results, String logPattern, Object... logArgs) {
        if (results.isEmpty()) {
            return Optional.empty();
        }

        if (results.size() > 1) {
            // Build the argument array generically so the placeholders in logPattern
            // ("Found {}" + logPattern + "deleting {}") always match the arguments,
            // regardless of how many values logArgs carries.
            Object[] args = new Object[logArgs.length + 2];
            args[0] = results.size();
            System.arraycopy(logArgs, 0, args, 1, logArgs.length);
            args[args.length - 1] = results.size() - 1;
            log.warn(
                    "Found {} duplicate cache entries for " + logPattern + ", keeping first and deleting {} duplicates",
                    args);
            for (int i = 1; i < results.size(); i++) {
                repository.delete(results.get(i));
            }
        }

        return Optional.of(results.get(0));
    }

    /**
     * Find all cached blocks at exact world coordinates (across all layers and models).
     */
    @Transactional(readOnly = true)
    public List<WEditCache> findByWorldIdAndPosition(String worldId, int x, int y, int z) {
        return repository.findByWorldIdAndXAndYAndZ(worldId, x, y, z);
    }

    @Transactional(readOnly = true)
    public boolean existsByWorldIdAndChunk(String id, String chunkKey) {
        return repository.existsByWorldIdAndChunk(id, chunkKey);
    }

    /**
     * Find all cached blocks for a base worldId across all editor instances (epochs).
     * Searches all editor instances (worldId::e-0, worldId::e-1, ...).
     *
     * @param baseWorldId Base world identifier (without instance suffix)
     * @param layerDataId Layer data identifier
     * @return List of cached blocks across all epochs
     */
    @Transactional(readOnly = true)
    public List<WEditCache> findByBaseWorldIdAndLayerDataId(String baseWorldId, String layerDataId) {
        String regex = editorInstancesOf(baseWorldId);
        return repository.findByWorldIdRegexAndLayerDataId(regex, layerDataId);
    }

    /**
     * Count cached blocks for a base worldId across all editor instances.
     *
     * @param baseWorldId Base world identifier (without instance suffix)
     * @param layerDataId Layer data identifier
     * @return Number of cached blocks across all epochs
     */
    @Transactional(readOnly = true)
    public long countByBaseWorldIdAndLayerDataId(String baseWorldId, String layerDataId) {
        String regex = editorInstancesOf(baseWorldId);
        return repository.countByWorldIdRegexAndLayerDataId(regex, layerDataId);
    }

    /**
     * Find all cached blocks for a base worldId across all editor instances.
     *
     * @param baseWorldId Base world identifier (without instance suffix)
     * @return List of cached blocks across all epochs
     */
    @Transactional(readOnly = true)
    public List<WEditCache> findByBaseWorldId(String baseWorldId) {
        String regex = editorInstancesOf(baseWorldId);
        return repository.findByWorldIdRegex(regex);
    }

    /** Pattern of the editor instances of a world, see {@link WorldId#isEditorInstance()}. */
    private static String editorInstancesOf(String baseWorldId) {
        return "^" + Pattern.quote(WorldId.worldWithInstance(baseWorldId, "e-")) + "\\d+$";
    }

    /**
     * Get distinct worldIds from cached blocks for a base worldId and layer.
     * Used to find which epoch instances have cached data for a layer.
     *
     * @param baseWorldId Base world identifier
     * @param layerDataId Layer data identifier
     * @return Set of distinct worldIds
     */
    @Transactional(readOnly = true)
    public List<String> findDistinctWorldIdsByBaseWorldIdAndLayerDataId(String baseWorldId, String layerDataId) {
        return findByBaseWorldIdAndLayerDataId(baseWorldId, layerDataId).stream()
                .map(WEditCache::getWorldId)
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * Delete ALL cached blocks of a world (regardless of layer). Owner-level bulk
     * operation so callers do not query the WEditCache collection directly
     * (data ownership).
     *
     * @param worldId World identifier
     * @return number of deleted cache entries
     */
    @Transactional
    public long deleteByWorldId(String worldId) {
        long deleted = mongoTemplate
                .remove(new Query(Criteria.where("worldId").is(worldId)), WEditCache.class)
                .getDeletedCount();
        log.info("Deleted {} edit cache entries for world {}", deleted, worldId);
        return deleted;
    }

    /**
     * Distinct world IDs that have cached blocks (owner-level; avoids callers
     * querying the WEditCache collection directly).
     *
     * @return List of world IDs with cached blocks
     */
    @Transactional(readOnly = true)
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WEditCache.class, String.class);
    }
}
