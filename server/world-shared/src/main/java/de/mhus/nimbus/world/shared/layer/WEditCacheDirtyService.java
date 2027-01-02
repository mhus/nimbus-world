package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.WLayerModelChange.Action;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for managing WEditCacheDirty entities.
 * Handles the work queue for merging cached edits into layers.
 * Scheduled task processes pending dirty entries and commits changes to layers.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WEditCacheDirtyService {

    private final WEditCacheDirtyRepository dirtyRepository;
    private final WEditCacheService cacheService;
    private final WDirtyChunkService dirtyChunkService;
    private final LayerWriteLock writeLock;
    private final WLayerService layerService;
    private final WLayerModelRepository modelRepository;
    private final WLayerModelChangeService changeService;
    private final WLayerTerrainChangeService terrainChangeService;
    private final MongoTemplate mongoTemplate;

    private static final int MAX_ENTRIES_PER_CYCLE = 10;

    /**
     * Mark a layer as dirty (has pending changes in edit cache).
     * If already dirty, does nothing (keeps original timestamp).
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     */
    @Transactional
    public void markLayerDirty(String worldId, String layerDataId) {
        if (dirtyRepository.existsByWorldIdAndLayerDataId(worldId, layerDataId)) {
            log.debug("Layer already marked dirty: worldId={}, layerDataId={}", worldId, layerDataId);
            return;
        }

        WEditCacheDirty dirty = WEditCacheDirty.builder()
                .worldId(worldId)
                .layerDataId(layerDataId)
                .build();
        dirty.touch();
        dirtyRepository.save(dirty);

        log.info("Marked layer dirty: worldId={}, layerDataId={}", worldId, layerDataId);
    }

    /**
     * Clear dirty flag for a layer (after successful processing).
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     */
    @Transactional
    public void clearDirty(String worldId, String layerDataId) {
        dirtyRepository.deleteByWorldIdAndLayerDataId(worldId, layerDataId);
        log.debug("Cleared dirty flag: worldId={}, layerDataId={}", worldId, layerDataId);
    }

    /**
     * Check if a layer is marked as dirty.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return true if layer is dirty
     */
    @Transactional(readOnly = true)
    public boolean isDirty(String worldId, String layerDataId) {
        return dirtyRepository.existsByWorldIdAndLayerDataId(worldId, layerDataId);
    }

    /**
     * Get all dirty layers for a world.
     *
     * @param worldId World identifier
     * @return List of dirty entries
     */
    @Transactional(readOnly = true)
    public List<WEditCacheDirty> getDirtyLayers(String worldId) {
        return dirtyRepository.findByWorldId(worldId);
    }

    /**
     * Get all dirty layers ordered by age (oldest first).
     *
     * @return List of dirty entries
     */
    @Transactional(readOnly = true)
    public List<WEditCacheDirty> getAllDirtyLayers() {
        return dirtyRepository.findAllByOrderByCreatedAtAsc();
    }

    /**
     * Delete ALL dirty markers of a world (regardless of layer). Owner-level bulk
     * operation so callers do not query the WEditCacheDirty collection directly
     * (data ownership).
     *
     * @param worldId World identifier
     * @return number of deleted dirty markers
     */
    @Transactional
    public long deleteByWorldId(String worldId) {
        long deleted = mongoTemplate
                .remove(new Query(Criteria.where("worldId").is(worldId)), WEditCacheDirty.class)
                .getDeletedCount();
        log.info("Deleted {} edit cache dirty markers for world {}", deleted, worldId);
        return deleted;
    }

    /**
     * Distinct world IDs that have dirty markers (owner-level; avoids callers
     * querying the WEditCacheDirty collection directly).
     *
     * @return List of world IDs with dirty markers
     */
    @Transactional(readOnly = true)
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WEditCacheDirty.class, String.class);
    }

    /**
     * Scheduled task that processes pending dirty layers.
     * Merges cached edits into layers and marks affected chunks dirty.
     * Uses Redis locks to prevent concurrent processing across pods.
     */
    @Scheduled(fixedDelayString = "#{${world.edit-cache.processing-interval-ms:10000}}")
    @ConditionalOnProperty(
            value = "nimbus.services.edit-cache-processing",
            havingValue = "true",
            matchIfMissing = false)
    public void processEditCacheDirty() {
        try {
            List<WEditCacheDirty> dirtyEntries =
                    dirtyRepository.findAllByOrderByCreatedAtAsc(PageRequest.of(0, MAX_ENTRIES_PER_CYCLE));

            if (dirtyEntries.isEmpty()) {
                log.trace("No dirty edit cache entries to process");
                return;
            }

            log.debug("Found {} dirty edit cache entries to process", dirtyEntries.size());

            int processed = 0;
            int skipped = 0;
            int failed = 0;

            for (WEditCacheDirty dirty : dirtyEntries) {

                try {
                    if (writeLock.tryRun(
                            baseWorldIdOf(dirty.getWorldId()),
                            dirty.getLayerDataId(),
                            () -> processIfStillDirty(dirty.getWorldId(), dirty.getLayerDataId()))) {
                        processed++;
                    } else {
                        log.debug(
                                "Layer is locked by another pod, skipping: worldId={}, layerDataId={}",
                                dirty.getWorldId(),
                                dirty.getLayerDataId());
                        skipped++;
                    }
                } catch (Exception e) {
                    log.error(
                            "Error processing dirty layer: worldId={}, layerDataId={}",
                            dirty.getWorldId(),
                            dirty.getLayerDataId(),
                            e);
                    failed++;
                }
            }

            if (processed > 0 || failed > 0) {
                log.info(
                        "Edit cache dirty processing cycle: processed={} skipped={} failed={} remaining={}",
                        processed,
                        skipped,
                        failed,
                        dirtyEntries.size() - processed - skipped - failed);
            }

        } catch (Exception e) {
            log.error("Error during edit cache dirty processing cycle", e);
        }
    }

    /**
     * Another pod may have written the layer since it was read from the queue. Blocks
     * that are cached now would be drafts nobody has committed.
     */
    private void processIfStillDirty(String worldId, String layerDataId) {
        if (!isDirty(worldId, layerDataId)) {
            return;
        }
        try {
            requireEpoch(worldId, layerDataId);
        } catch (IllegalArgumentException e) {
            log.error("Blocks stay uncommitted: {}", e.getMessage());
            clearDirty(worldId, layerDataId);
            return;
        }
        processLayer(worldId, layerDataId);
    }

    /**
     * Blocks that were drafted in an epoch must not get into a layer of other epochs.
     *
     * @throws IllegalArgumentException if the layer does not belong to the epoch of the editors
     */
    private void requireEpoch(String worldId, String layerDataId) {
        WorldId world = WorldId.of(worldId).orElse(null);
        if (world == null || !world.isEditorInstance()) {
            return;
        }
        layerService
                .findByWorldIdAndLayerDataId(world.toBaseWorldId().getId(), layerDataId)
                .filter(layer -> !WLayerService.isOpenInEpoch(layer, world.getEditorEpoch()))
                .ifPresent(layer -> {
                    throw new IllegalArgumentException("Layer " + layer.getName() + " does not belong to epoch "
                            + world.getEditorEpoch() + ", only to " + layer.getEpoches());
                });
    }

    private static String baseWorldIdOf(String worldId) {
        return WorldId.of(worldId).map(wid -> wid.toBaseWorldId().getId()).orElse(worldId);
    }

    /**
     * Process a single dirty layer - merge cached edits into layer.
     * This method:
     * 1. Loads all cached blocks for the layer
     * 2. Writes them to WLayerModel
     * 3. Deletes the cached blocks
     * 4. Creates WDirtyChunk entries for affected chunks
     * 5. Removes the dirty flag
     * The caller holds the write lock of the layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     */
    private void processLayer(String worldId, String layerDataId) {
        log.info("Processing dirty layer: worldId={}, layerDataId={}", worldId, layerDataId);

        // Load all cached blocks for this layer (EditCache uses the original worldId incl. instance)
        List<WEditCache> cachedBlocks = cacheService.findByWorldIdAndLayerDataId(worldId, layerDataId);

        if (cachedBlocks.isEmpty()) {
            log.warn("No cached blocks found for dirty layer: worldId={}, layerDataId={}", worldId, layerDataId);
            clearDirty(worldId, layerDataId);
            return;
        }

        mergeIntoLayer(worldId, layerDataId, cachedBlocks);

        // Remove dirty flag (dirty entries use original worldId)
        clearDirty(worldId, layerDataId);
    }

    /**
     * Write cached blocks into their layer and delete them from the cache.
     * The caller holds the write lock of the layer.
     */
    private void mergeIntoLayer(String worldId, String layerDataId, List<WEditCache> cachedBlocks) {
        log.debug("Found {} cached blocks to merge into layer", cachedBlocks.size());

        // Convert to base worldId for all layer/terrain/chunk operations.
        // EditCache is stored with instance worldId (e.g. "earth616:westview::e-0"),
        // but WLayer, WLayerTerrain, WLayerModel, WDirtyChunk use the base worldId.
        String baseWorldId = baseWorldIdOf(worldId);

        // Get affected chunks for marking dirty after merge
        Set<String> affectedChunks = cachedBlocks.stream()
                .map(WEditCache::getChunk)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        // Get layer information (layers use base worldId)
        Optional<WLayer> layerOpt = layerService.findByWorldIdAndLayerDataId(baseWorldId, layerDataId);
        if (layerOpt.isEmpty()) {
            log.error("Layer not found: worldId={} (base={}), layerDataId={}", worldId, baseWorldId, layerDataId);
            return;
        }
        WLayer layer = layerOpt.get();

        // Write blocks based on layer type (use base worldId)
        if (layer.getLayerType() == LayerType.MODEL) {
            mergeBlocksIntoLayerModel(baseWorldId, layerDataId, cachedBlocks);
            log.info("Merged {} blocks into WLayerModel for layerDataId={}", cachedBlocks.size(), layerDataId);
        } else if (layer.getLayerType() == LayerType.GROUND) {
            mergeBlocksIntoLayerTerrain(baseWorldId, layerDataId, cachedBlocks);
            log.info("Merged {} blocks into WLayerTerrain for layerDataId={}", cachedBlocks.size(), layerDataId);
        } else {
            log.warn("Unknown layer type {}, cannot merge blocks", layer.getLayerType());
        }

        // Delete cached blocks after successful merge (EditCache uses original worldId)
        cacheService.deleteEntries(cachedBlocks);
        log.debug("Deleted {} cached blocks after merge", cachedBlocks.size());

        // Mark affected chunks as dirty for regeneration (use base worldId)
        dirtyChunkService.markChunksDirty(
                baseWorldId, new ArrayList<>(affectedChunks), "edit_cache_applied:layer=" + layerDataId);
        log.debug("Marked {} chunks as dirty", affectedChunks.size());

        log.info(
                "Successfully processed dirty layer: worldId={} (base={}), layerDataId={}, blocks={}, chunks={}",
                worldId,
                baseWorldId,
                layerDataId,
                cachedBlocks.size(),
                affectedChunks.size());
    }

    /**
     * Trigger immediate processing of a specific layer (for "Apply Changes").
     * Marks layer dirty and then processes it immediately.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     */
    @Transactional
    public void applyChanges(String worldId, String layerDataId) {
        log.info("Apply changes requested: worldId={}, layerDataId={}", worldId, layerDataId);
        // The scheduler of another pod finds the dirty marker at once, so the lock comes first
        writeLock.call(baseWorldIdOf(worldId), layerDataId, () -> {
            requireEpoch(worldId, layerDataId);
            applyLocked(worldId, layerDataId);
            return null;
        });
    }

    /**
     * Apply the changes at some positions, the others stay uncommitted.
     *
     * @param modelName null for GROUND layers
     */
    @Transactional
    public void applyChanges(String worldId, String layerDataId, String modelName, Set<Vector3Int> positions) {
        writeLock.call(baseWorldIdOf(worldId), layerDataId, () -> {
            requireEpoch(worldId, layerDataId);
            // Without a dirty marker, the scheduler would commit all blocks of the layer
            List<WEditCache> cachedBlocks = cacheService.findBlocks(worldId, layerDataId, modelName, positions);
            if (!cachedBlocks.isEmpty()) {
                mergeIntoLayer(worldId, layerDataId, cachedBlocks);
            }
            return null;
        });
    }

    private void applyLocked(String worldId, String layerDataId) {
        // Check if there are any cached blocks
        long cachedCount = cacheService.countByWorldIdAndLayerDataId(worldId, layerDataId);
        if (cachedCount == 0) {
            log.warn("No cached changes to apply: worldId={}, layerDataId={}", worldId, layerDataId);
            return;
        }

        // Mark dirty and process immediately
        markLayerDirty(worldId, layerDataId);
        processLayer(worldId, layerDataId);
    }

    /**
     * Discard all changes for a layer (for "Discard Changes").
     * Deletes all cached blocks and marks affected chunks dirty for refresh.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return Number of discarded blocks
     */
    @Transactional
    public long discardChanges(String worldId, String layerDataId) {
        List<WEditCache> cachedBlocks = cacheService.findByWorldIdAndLayerDataId(worldId, layerDataId);
        long deletedCount = cacheService.deleteByWorldIdAndLayerDataId(worldId, layerDataId);
        refreshDiscardedChunks(worldId, layerDataId, cachedBlocks);
        if (isDirty(worldId, layerDataId)) {
            clearDirty(worldId, layerDataId);
        }
        return deletedCount;
    }

    /**
     * Discard the changes of one model, those of the other models of the layer are kept.
     *
     * @return Number of discarded blocks
     */
    @Transactional
    public long discardChanges(String worldId, String layerDataId, String modelName) {
        List<WEditCache> cachedBlocks = cacheService.findByWorldIdAndLayerDataId(worldId, layerDataId).stream()
                .filter(cache -> modelName.equals(cache.getModelName()))
                .toList();
        long deletedCount = cacheService.deleteByWorldIdAndLayerDataIdAndModelName(worldId, layerDataId, modelName);
        refreshDiscardedChunks(worldId, layerDataId, cachedBlocks);
        return deletedCount;
    }

    /**
     * Discard the changes at some positions, there the committed blocks are shown again.
     *
     * @param modelName null for GROUND layers
     */
    @Transactional
    public void discardChanges(String worldId, String layerDataId, String modelName, Set<Vector3Int> positions) {
        refreshDiscardedChunks(
                worldId, layerDataId, cacheService.deleteBlocks(worldId, layerDataId, modelName, positions));
    }

    /** Let the clients load the chunks again that showed discarded blocks. */
    private void refreshDiscardedChunks(String worldId, String layerDataId, List<WEditCache> cachedBlocks) {
        // Chunks belong to the base world, the edit cache to the editor instance
        String baseWorldId = baseWorldIdOf(worldId);
        Set<String> affectedChunks = cachedBlocks.stream()
                .map(WEditCache::getChunk)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!affectedChunks.isEmpty()) {
            dirtyChunkService.markChunksDirty(
                    baseWorldId, new ArrayList<>(affectedChunks), "edit_cache_discarded:layer=" + layerDataId);
        }
        log.info(
                "Discarded {} cached blocks: worldId={}, layerDataId={}, chunks={}",
                cachedBlocks.size(),
                worldId,
                layerDataId,
                affectedChunks.size());
    }

    /**
     * Merge cached blocks into WLayerModel.
     * Transforms world coordinates to layer-relative coordinates (with inverse rotation).
     * Merges blocks into existing WLayerModel content.
     * Groups blocks by modelName and merges them into the corresponding models.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param cachedBlocks List of cached blocks to merge
     */
    private void mergeBlocksIntoLayerModel(String worldId, String layerDataId, List<WEditCache> cachedBlocks) {
        // Get all models for this layer (ordered by overlay order)
        List<WLayerModel> models = new ArrayList<>(modelRepository.findByLayerDataIdOrderByOrder(layerDataId));

        // Group cached blocks by modelName
        Map<String, List<WEditCache>> blocksByModel = cachedBlocks.stream()
                .collect(Collectors.groupingBy(cache -> cache.getModelName() != null ? cache.getModelName() : ""));

        log.debug("Merging blocks into {} models: total blocks={}", blocksByModel.size(), cachedBlocks.size());

        // Track affected model IDs for terrain regeneration
        Set<String> affectedModelIds = new HashSet<>();

        // Process each model group
        for (Map.Entry<String, List<WEditCache>> entry : blocksByModel.entrySet()) {
            String modelName = entry.getKey();
            List<WEditCache> modelBlocks = entry.getValue();

            // Find model by name
            WLayerModel model = null;
            if (modelName.isEmpty()) {
                // Blocks without modelName - use first model as fallback
                if (models.isEmpty()) {
                    throw new IllegalStateException("There is no model for " + modelBlocks.size()
                            + " blocks without a model name in layer " + layerDataId);
                }
                log.warn("Found {} blocks without modelName, using first model as fallback", modelBlocks.size());
                model = models.get(0);
            } else {
                // Find model by name
                for (WLayerModel m : models) {
                    if (modelName.equals(m.getName())) {
                        model = m;
                        break;
                    }
                }
            }

            // Merge blocks into this model, a new one is created by its first commit
            boolean created = model == null;
            if (created) {
                model = createModel(worldId, layerDataId, modelName, modelBlocks, models);
                models.add(model);
            }
            WLayerModel before =
                    created ? null : layerService.loadModelById(model.getId()).orElseThrow();
            WLayerModel after = mergeBlocksIntoSingleModel(worldId, model, modelBlocks);
            changeService.record(created ? Action.PLACE : Action.EDIT, before, after);

            // Track this model for terrain regeneration
            affectedModelIds.add(model.getId());
        }

        // Regenerate WLayerTerrain for affected models
        if (!affectedModelIds.isEmpty()) {
            log.info(
                    "Regenerating terrain for {} affected models: layerDataId={}",
                    affectedModelIds.size(),
                    layerDataId);
            int chunksRegenerated = layerService.recreateTerrainForModels(worldId, layerDataId, affectedModelIds, true);
            log.info(
                    "Terrain regeneration completed: layerDataId={} models={} chunks={}",
                    layerDataId,
                    affectedModelIds.size(),
                    chunksRegenerated);
        }
    }

    /** Create an empty model above the others, mounted at the center of the bottom of its blocks. */
    private WLayerModel createModel(
            String worldId, String layerDataId, String name, List<WEditCache> blocks, List<WLayerModel> models) {
        var x = blocks.stream().mapToInt(WEditCache::getX).summaryStatistics();
        var z = blocks.stream().mapToInt(WEditCache::getZ).summaryStatistics();
        WLayerModel model = WLayerModel.builder()
                .worldId(worldId)
                .layerDataId(layerDataId)
                .name(name)
                .title(name)
                .mountX(Math.floorDiv(x.getMin() + x.getMax(), 2))
                .mountY(blocks.stream().mapToInt(WEditCache::getY).min().orElseThrow())
                .mountZ(Math.floorDiv(z.getMin() + z.getMax(), 2))
                .order(ModelEditService.nextOrder(models))
                .build();
        model.touchCreate();
        return layerService.saveModel(model);
    }

    /**
     * Merge cached blocks into a single WLayerModel.
     *
     * @param worldId World identifier
     * @param model Target model
     * @param cachedBlocks Blocks to merge
     * @return Saved model
     */
    private WLayerModel mergeBlocksIntoSingleModel(String worldId, WLayerModel model, List<WEditCache> cachedBlocks) {
        log.debug(
                "Merging blocks into model: modelId={}, mountPoint=({},{},{}), rotation={}",
                model.getId(),
                model.getMountX(),
                model.getMountY(),
                model.getMountZ(),
                model.getRotation());

        // Build position index of existing blocks
        List<LayerBlock> content = model.getContent();
        if (content == null) {
            content = new ArrayList<>();
            model.setContent(content);
        }

        Map<String, LayerBlock> blockIndex = new HashMap<>();
        for (LayerBlock layerBlock : content) {
            if (layerBlock.getBlock() != null && layerBlock.getBlock().getPosition() != null) {
                de.mhus.nimbus.generated.types.Vector3Int pos =
                        layerBlock.getBlock().getPosition();
                String posKey = pos.getX() + ":" + pos.getY() + ":" + pos.getZ();
                blockIndex.put(posKey, layerBlock);
            }
        }

        log.debug("Existing blocks in model: {}", blockIndex.size());

        // Transform and merge each cached block
        int added = 0;
        int updated = 0;
        ModelTransform transform = ModelTransform.of(model);
        for (WEditCache cache : cachedBlocks) {
            de.mhus.nimbus.generated.types.Block block = cache.getBlock().getBlock();

            // Transform to model coordinates, the inverse of the terrain generation
            de.mhus.nimbus.generated.types.Block worldBlock = cloneBlockWithPosition(
                    block,
                    de.mhus.nimbus.generated.types.Vector3Int.builder()
                            .x(cache.getX())
                            .y(cache.getY())
                            .z(cache.getZ())
                            .build());
            de.mhus.nimbus.generated.types.Block transformedBlock = transform.toLocal(worldBlock);
            de.mhus.nimbus.generated.types.Vector3Int relativePos = transformedBlock.getPosition();

            // Create LayerBlock
            LayerBlock layerBlock = LayerBlock.builder()
                    .block(transformedBlock)
                    .group(cache.getBlock().getGroup())
                    .metadata(cache.getBlock().getMetadata())
                    .build();

            // Add or update in index
            String posKey = relativePos.getX() + ":" + relativePos.getY() + ":" + relativePos.getZ();
            if (blockIndex.containsKey(posKey)) {
                updated++;
            } else {
                added++;
            }
            blockIndex.put(posKey, layerBlock);
        }

        // Rebuild content list from index
        List<LayerBlock> newContent = new ArrayList<>(blockIndex.values());

        // Update model using layerService
        WLayerModel saved = layerService
                .updateModel(model.getId(), m -> m.setContent(newContent))
                .orElseThrow(() -> new IllegalStateException("Model not found: " + model.getName()));

        log.info(
                "Merged blocks into model: modelId={}, added={}, updated={}, total={}",
                model.getId(),
                added,
                updated,
                newContent.size());
        return saved;
    }

    /**
     * Clone a block with a new position.
     *
     * @param original Original block
     * @param newPosition New position
     * @return Cloned block with new position
     */
    private de.mhus.nimbus.generated.types.Block cloneBlockWithPosition(
            de.mhus.nimbus.generated.types.Block original, de.mhus.nimbus.generated.types.Vector3Int newPosition) {

        de.mhus.nimbus.generated.types.Block cloned = new de.mhus.nimbus.generated.types.Block();
        cloned.setBlockTypeId(original.getBlockTypeId());
        cloned.setPosition(newPosition);
        cloned.setOffsets(original.getOffsets());
        cloned.setRotation(original.getRotation());
        cloned.setFaceVisibility(original.getFaceVisibility());
        cloned.setStatus(original.getStatus());
        cloned.setModifiers(original.getModifiers());
        cloned.setMetadata(original.getMetadata());
        cloned.setLevel(original.getLevel());
        cloned.setSource(original.getSource());

        return cloned;
    }

    /**
     * Merge cached blocks into WLayerTerrain (for GROUND type layers).
     * Groups blocks by chunk and merges them into existing terrain chunk data.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param cachedBlocks List of cached blocks to merge
     */
    private void mergeBlocksIntoLayerTerrain(String worldId, String layerDataId, List<WEditCache> cachedBlocks) {
        // Group cached blocks by chunk
        Map<String, List<WEditCache>> blocksByChunk =
                cachedBlocks.stream().collect(Collectors.groupingBy(WEditCache::getChunk));

        log.debug("Merging blocks into terrain: chunks={}, totalBlocks={}", blocksByChunk.size(), cachedBlocks.size());

        String commitId = UUID.randomUUID().toString();
        int chunksProcessed = 0;
        int blocksAdded = 0;
        int blocksUpdated = 0;
        int blocksRemoved = 0;

        for (Map.Entry<String, List<WEditCache>> entry : blocksByChunk.entrySet()) {
            String chunkKey = entry.getKey();
            List<WEditCache> chunkBlocks = entry.getValue();

            // Load existing terrain chunk data
            Optional<LayerChunkData> chunkDataOpt = layerService.loadTerrainChunk(worldId, layerDataId, chunkKey);

            LayerChunkData chunkData;
            if (chunkDataOpt.isPresent()) {
                chunkData = chunkDataOpt.get();
            } else {
                // Create new chunk data if not exists
                chunkData = new LayerChunkData();
                chunkData.setBlocks(new ArrayList<>());
            }

            // Build position index of existing blocks
            List<LayerBlock> blocks = chunkData.getBlocks();
            if (blocks == null) {
                blocks = new ArrayList<>();
                chunkData.setBlocks(blocks);
            }

            Map<String, LayerBlock> blockIndex = new HashMap<>();
            for (LayerBlock layerBlock : blocks) {
                if (layerBlock.getBlock() != null && layerBlock.getBlock().getPosition() != null) {
                    de.mhus.nimbus.generated.types.Vector3Int pos =
                            layerBlock.getBlock().getPosition();
                    String posKey = pos.getX() + ":" + pos.getY() + ":" + pos.getZ();
                    blockIndex.put(posKey, layerBlock);
                }
            }

            List<TerrainBlockChange> changes = new ArrayList<>();

            // Merge cached blocks into chunk
            for (WEditCache cache : chunkBlocks) {
                de.mhus.nimbus.generated.types.Block block = cache.getBlock().getBlock();
                de.mhus.nimbus.generated.types.Vector3Int pos = block.getPosition();
                String posKey = pos.getX() + ":" + pos.getY() + ":" + pos.getZ();

                // Check if block is AIR (removal)
                boolean isAir = de.mhus.nimbus.world.shared.world.BlockUtil.isAirType(block.getBlockTypeId());

                LayerBlock before = blockIndex.get(posKey);
                if (isAir) {
                    // Remove block if exists
                    if (before != null) {
                        blockIndex.remove(posKey);
                        changes.add(new TerrainBlockChange(pos, before, null));
                        blocksRemoved++;
                        log.trace("Removed block at {}", posKey);
                    }
                } else {
                    // Add or update block
                    LayerBlock layerBlock = LayerBlock.builder()
                            .block(block)
                            .group(cache.getBlock().getGroup())
                            .metadata(cache.getBlock().getMetadata())
                            .build();

                    if (!layerBlock.equals(before)) {
                        changes.add(new TerrainBlockChange(pos, before, layerBlock));
                    }
                    if (before != null) {
                        blocksUpdated++;
                    } else {
                        blocksAdded++;
                    }
                    blockIndex.put(posKey, layerBlock);
                }
            }

            // Rebuild block list from index
            List<LayerBlock> newBlocks = new ArrayList<>(blockIndex.values());
            chunkData.setBlocks(newBlocks);

            // Recorded first, so that a commit that fails halfway can be undone
            terrainChangeService.record(worldId, layerDataId, commitId, null, chunkKey, changes);

            // Save terrain chunk data
            layerService.saveTerrainChunk(worldId, layerDataId, chunkKey, chunkData);
            chunksProcessed++;

            log.trace("Merged chunk {}: blocks={}", chunkKey, newBlocks.size());
        }
        terrainChangeService.prune(layerDataId);

        log.info(
                "Merged blocks into terrain: layerDataId={}, chunks={}, added={}, updated={}, removed={}",
                layerDataId,
                chunksProcessed,
                blocksAdded,
                blocksUpdated,
                blocksRemoved);
    }
}
