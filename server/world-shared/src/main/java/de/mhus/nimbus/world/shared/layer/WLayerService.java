package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.shared.types.SchemaVersion;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.EpochArrayHelper;
import de.mhus.nimbus.world.shared.world.EpochProcessResult;
import de.mhus.nimbus.world.shared.world.StorageProvider;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.*;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Service for layer management (CRUD operations).
 *
 * Layers exist separately for each world/zone.
 * Instances CANNOT have their own layers - always taken from the defined world.
 * Branches can have copied layers (TODO: not yet implemented).
 * - Layers must be copied first before they can be modified in a branch.
 * - When generating chunks in branches, check for copied layers.
 * List loading does NOT fall back to main world.
 *
 * IMPORTANT: This service uses String worldId parameters.
 * Callers must ensure instances are filtered out before calling (use worldId.withoutInstance()).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WLayerService implements StorageProvider {

    public static final String STORAGE_SCHEMA = "WLayerTerrainStorage";
    public static final SchemaVersion STORAGE_SCHEMA_VERSION = SchemaVersion.create("1.0.1");

    /** A layer without epochs would not be visible at all, epoch-create takes it over to later ones. */
    private static final int BASE_EPOCH = 0;

    private final WLayerRepository layerRepository;
    private final WLayerTerrainRepository terrainRepository;
    private final WLayerModelRepository modelRepository;
    private final LayerModelResolver modelResolver;
    private final WLayerModelChangeService modelChangeService;
    private final WLayerTerrainChangeService terrainChangeService;
    private final WDirtyChunkService dirtyChunkService;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final WWorldService worldService;
    private final MongoTemplate mongoTemplate;
    private final de.mhus.nimbus.world.shared.world.WChunkService chunkService;

    @Value("${nimbus.layer.terrain.compression.enabled:true}")
    private boolean compressionEnabled;

    // ==================== LAYER CRUD ====================

    /**
     * Create a new layer.
     *
     * NOTE: worldId should NOT include instance suffix (use worldId.withoutInstance()).
     *
     * @param worldId         World identifier (without instance)
     * @param name            Layer name (unique per world)
     * @param layerType       Layer type (GROUND or MODEL)
     * @param order           Overlay order
     * @param allChunks       True if affects all chunks
     * @param affectedChunks  List of affected chunks (if allChunks is false)
     * @param baseGround      True if this is the base ground layer
     * @return Created layer
     */
    @Transactional
    public WLayer createLayer(
            String worldId,
            String name,
            LayerType layerType,
            int order,
            boolean allChunks,
            List<String> affectedChunks,
            boolean baseGround) {
        // Validate
        if (Strings.isBlank(worldId)) {
            throw new IllegalArgumentException("worldId is required");
        }
        if (Strings.isBlank(name)) {
            throw new IllegalArgumentException("name is required");
        }
        if (layerType == null) {
            throw new IllegalArgumentException("layerType is required");
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }
        // Normalize to base worldId (without instance suffix)
        worldId = parsedWorldId.toBaseWorldId().getId();

        // Check for duplicate name
        if (layerRepository.findByWorldIdAndName(worldId, name).isPresent()) {
            throw new IllegalArgumentException("Layer with name '" + name + "' already exists in world " + worldId);
        }

        // Generate layerDataId
        String layerDataId = UUID.randomUUID().toString();

        // Create layer
        WLayer layer = WLayer.builder()
                .worldId(worldId)
                .name(name)
                .layerType(layerType)
                .layerDataId(layerDataId)
                .order(order)
                .allChunks(allChunks)
                .affectedChunks(affectedChunks != null ? affectedChunks : List.of())
                .enabled(true)
                .baseGround(baseGround)
                .epoches(new ArrayList<>(List.of(BASE_EPOCH)))
                .build();
        layer.touchCreate();

        WLayer saved = layerRepository.save(layer);
        log.info("Created layer: world={} name={} type={} order={}", worldId, name, layerType, order);

        return saved;
    }

    /**
     * The layer that is used by this name in an epoch: the one itself, or the one that was detached from it.
     */
    @Transactional(readOnly = true)
    public Optional<WLayer> findByWorldIdAndName(String worldId, String layerName, int epoch) {
        return findByWorldId(worldId, epoch).stream()
                .filter(layer -> layerName.equals(layer.getName()) || layerName.equals(layer.getOrigin()))
                .findFirst();
    }

    /**
     * Let a layer go on separately in some of its epochs. They get a copy with the same content, from now on changes
     * of one do not touch the other. The chunks stay as they are because nothing looks different yet.
     *
     * @param epoches epochs that leave the layer, at least one has to stay
     * @param newName name of the copy
     * @throws IllegalArgumentException if the layer does not belong to these epochs or the name is taken
     */
    @Transactional
    public WLayer detachEpoches(String worldId, String layerName, List<Integer> epoches, String newName) {
        String baseWorldId = WorldId.of(worldId).orElseThrow().toBaseWorldId().getId();
        WLayer source = layerRepository
                .findByWorldIdAndName(baseWorldId, layerName)
                .orElseThrow(() -> new IllegalArgumentException("Layer not found: " + layerName));
        List<Integer> staying = new ArrayList<>(source.getEpoches() == null ? List.of() : source.getEpoches());
        if (epoches.isEmpty() || !staying.containsAll(epoches)) {
            throw new IllegalArgumentException(
                    "Layer " + layerName + " belongs to the epochs " + staying + ", not to all of " + epoches);
        }
        staying.removeAll(epoches);
        if (staying.isEmpty()) {
            throw new IllegalArgumentException(
                    "Layer " + layerName + " belongs to no other epochs than " + epoches + ", it is separate already");
        }
        if (layerRepository.findByWorldIdAndName(baseWorldId, newName).isPresent()) {
            throw new IllegalArgumentException("Layer exists already: " + newName);
        }

        WLayer detached = WLayer.builder()
                .worldId(baseWorldId)
                .name(newName)
                .title(source.getTitle())
                .origin(source.getOrigin() == null ? source.getName() : source.getOrigin())
                .layerType(source.getLayerType())
                .layerDataId(UUID.randomUUID().toString())
                .allChunks(source.isAllChunks())
                .affectedChunks(source.getAffectedChunks())
                .order(source.getOrder())
                .enabled(source.isEnabled())
                .groups(new HashMap<>(source.getGroups() == null ? Map.of() : source.getGroups()))
                .baseGround(source.isBaseGround())
                .epoches(new ArrayList<>(epoches))
                .build();
        detached.touchCreate();
        // The data first, an epoch must never have a layer without it
        int models = copyModels(source, detached);
        int chunks = copyTerrain(source, detached);
        WLayer saved = layerRepository.save(detached);
        source.setEpoches(staying);
        source.touchUpdate();
        layerRepository.save(source);
        log.info(
                "Detached layer: world={} name={} newName={} epoches={} chunks={} models={}",
                baseWorldId,
                layerName,
                newName,
                epoches,
                chunks,
                models);
        return saved;
    }

    private int copyModels(WLayer source, WLayer target) {
        if (source.getLayerType() != LayerType.MODEL) {
            return 0;
        }
        List<WLayerModel> copies = modelRepository.findByLayerDataIdOrderByOrder(source.getLayerDataId()).stream()
                .map(model -> model.toBuilder()
                        .id(null)
                        .layerDataId(target.getLayerDataId())
                        .build())
                .toList();
        copies.forEach(WLayerModel::touchCreate);
        modelRepository.saveAll(copies);
        return copies.size();
    }

    private int copyTerrain(WLayer source, WLayer target) {
        List<WLayerTerrain> copies = new ArrayList<>();
        for (WLayerTerrain terrain :
                terrainRepository.findByWorldIdAndLayerDataId(source.getWorldId(), source.getLayerDataId())) {
            WLayerTerrain copy = WLayerTerrain.builder()
                    .worldId(target.getWorldId())
                    .layerDataId(target.getLayerDataId())
                    .chunkKey(terrain.getChunkKey())
                    .storageId(
                            terrain.getStorageId() == null
                                    ? null
                                    : storageService.duplicate(terrain.getStorageId(), target.getWorldId()))
                    .compressed(terrain.isCompressed())
                    .build();
            copy.touchCreate();
            copies.add(copy);
        }
        terrainRepository.saveAll(copies);
        return copies.size();
    }

    /**
     * Update a layer using a Consumer.
     *
     * @param worldId   World identifier
     * @param layerName Layer name
     * @param updater   Consumer to modify the layer
     * @return Updated layer
     */
    @Transactional
    public Optional<WLayer> updateLayer(String worldId, String layerName, Consumer<WLayer> updater) {
        Optional<WLayer> layerOpt = layerRepository.findByWorldIdAndName(worldId, layerName);
        if (layerOpt.isEmpty()) {
            return Optional.empty();
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance or collection worldId");
        }

        WLayer layer = layerOpt.get();
        updater.accept(layer);
        layer.touchUpdate();

        WLayer saved = layerRepository.save(layer);
        log.info("Updated layer: world={} name={}", worldId, layerName);

        // Mark affected chunks as dirty
        markAffectedChunksDirty(saved, "layer_updated");

        return Optional.of(saved);
    }

    /**
     * Delete a layer and its associated data.
     *
     * @param worldId   World identifier
     * @param layerName Layer name
     * @return True if deleted
     */
    @Transactional
    public boolean deleteLayer(String worldId, String layerName) {
        Optional<WLayer> layerOpt = layerRepository.findByWorldIdAndName(worldId, layerName);
        if (layerOpt.isEmpty()) {
            return false;
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if ((parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) || parsedWorldId.isCollection()) {
            throw new IllegalArgumentException("Cannot create layer for player instance or collection worldId");
        }

        WLayer layer = layerOpt.get();

        // Mark affected chunks as dirty before deletion
        markAffectedChunksDirty(layer, "layer_deleted");

        // Delete associated data
        if (layer.getLayerType() == LayerType.GROUND) {
            deleteTerrainData(layer.getWorldId(), layer.getLayerDataId());
        } else if (layer.getLayerType() == LayerType.MODEL) {
            modelRepository.deleteByLayerDataId(layer.getLayerDataId());
            modelChangeService.deleteByLayerDataId(layer.getLayerDataId());
        }

        // Delete layer
        layerRepository.delete(layer);
        log.info("Deleted layer: world={} name={} type={}", worldId, layerName, layer.getLayerType());

        return true;
    }

    /**
     * Find a layer by ID. -- TODO this is not a good option.
     */
    @Transactional(readOnly = true)
    @Deprecated
    public Optional<WLayer> findById(String id) {
        return layerRepository.findById(id);
    }

    /**
     * Find a layer by world and name.
     */
    @Transactional(readOnly = true)
    public Optional<WLayer> findLayer(String worldId, String layerName) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdAndName(
                parsedWorldId.toBaseWorldId().getId(), layerName);
    }

    /**
     * Find a layer by world and name (alias for REST API).
     */
    @Transactional(readOnly = true)
    public Optional<WLayer> findByWorldIdAndName(String worldId, String layerName) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdAndName(
                parsedWorldId.toBaseWorldId().getId(), layerName);
    }

    /**
     * Find a layer by world ID and layer data ID.
     * This is the preferred method as only worldId + layerDataId is guaranteed unique.
     */
    @Transactional(readOnly = true)
    public Optional<WLayer> findByWorldIdAndLayerDataId(String worldId, String layerDataId) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdAndLayerDataId(
                parsedWorldId.toBaseWorldId().getId(), layerDataId);
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Find all layers for a world.
     * No fallback to parent world - returns only layers in this specific world.
     *
     * NOTE: worldId should NOT include instance suffix (use worldId.withoutInstance()).
     */
    @Transactional(readOnly = true)
    public List<WLayer> findLayersByWorld(String worldId) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdOrderByOrderAsc(
                parsedWorldId.toBaseWorldId().getId());
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Find all layers for a world (alias for REST API).
     * No fallback to parent world - returns only layers in this specific world.
     *
     * NOTE: worldId should NOT include instance suffix (use worldId.withoutInstance()).
     */
    @Transactional(readOnly = true)
    public List<WLayer> findByWorldId(String worldId) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdOrderByOrderAsc(
                parsedWorldId.toBaseWorldId().getId());
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Find all layers for a world with optional query filter.
     * No fallback to parent world - returns only layers in this specific world.
     *
     * NOTE: worldId should NOT include instance suffix (use worldId.withoutInstance()).
     */
    @Transactional(readOnly = true)
    public List<WLayer> findByWorldIdAndQuery(String worldId, String query) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        List<WLayer> all = layerRepository.findByWorldIdOrderByOrderAsc(
                parsedWorldId.toBaseWorldId().getId());

        // Apply search filter if provided
        if (query != null && !query.isBlank()) {
            all = filterByQuery(all, query);
        }

        return all;
    }

    private List<WLayer> filterByQuery(List<WLayer> layers, String query) {
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        return layers.stream()
                .filter(layer -> {
                    String name = layer.getName();
                    String id = layer.getId();
                    return (name != null && name.toLowerCase(Locale.ROOT).contains(lowerQuery))
                            || (id != null && id.toLowerCase(Locale.ROOT).contains(lowerQuery));
                })
                .collect(Collectors.toList());
    }

    // ==================== EPOCH-AWARE QUERIES ====================

    /**
     * Find all layers for a world filtered by epoch.
     */
    @Transactional(readOnly = true)
    public List<WLayer> findByWorldId(String worldId, int epoch) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdAndEpochesContainingOrderByOrderAsc(
                parsedWorldId.toBaseWorldId().getId(), epoch);
    }

    /**
     * Find all layers for a world with optional query filter, filtered by epoch.
     */
    @Transactional(readOnly = true)
    public List<WLayer> findByWorldIdAndQuery(String worldId, String query, int epoch) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        List<WLayer> all = layerRepository.findByWorldIdAndEpochesContainingOrderByOrderAsc(
                parsedWorldId.toBaseWorldId().getId(), epoch);

        if (query != null && !query.isBlank()) {
            all = filterByQuery(all, query);
        }

        return all;
    }

    /**
     * Find layers affecting a specific chunk filtered by epoch.
     */
    @Transactional(readOnly = true)
    public List<WLayer> getLayersAffectingChunk(String worldId, String chunkKey, int epoch) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot query layers for player instance worldId");
        }
        return layerRepository.findLayersAffectingChunkAndEpoch(worldId, chunkKey, epoch).stream()
                .sorted(Comparator.comparingInt(WLayer::getOrder))
                .collect(Collectors.toList());
    }

    /**
     * Find enabled layers for a world filtered by epoch.
     */
    @Transactional(readOnly = true)
    public List<WLayer> findEnabledByWorldId(String worldId, int epoch) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        return layerRepository.findByWorldIdAndEnabledAndEpochesContainingOrderByOrderAsc(
                parsedWorldId.toBaseWorldId().getId(), true, epoch);
    }

    /**
     * Save a layer.
     * Single document per worldId+name — no epoch pull needed (see readme/EPOCH_ENTITY_MANAGEMENT.md).
     */
    @Transactional
    public WLayer save(WLayer layer) {
        WorldId parsedWorldId = WorldId.of(layer.getWorldId()).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }
        return layerRepository.save(layer);
    }

    /**
     * Delete a layer by ID.
     */
    @Transactional
    public void delete(String id) {
        Optional<WLayer> layerOpt = layerRepository.findById(id);
        if (layerOpt.isPresent()) {
            WLayer layer = layerOpt.get();
            // Mark affected chunks as dirty before deletion
            markAffectedChunksDirty(layer, "layer_deleted");

            // Delete associated data
            if (layer.getLayerType() == LayerType.GROUND) {
                deleteTerrainData(layer.getWorldId(), layer.getLayerDataId());
            } else if (layer.getLayerType() == LayerType.MODEL) {
                modelRepository.deleteByLayerDataId(layer.getLayerDataId());
                modelChangeService.deleteByLayerDataId(layer.getLayerDataId());
            }

            // Delete layer
            layerRepository.deleteById(id);
            log.info("Deleted layer: id={} name={} type={}", id, layer.getName(), layer.getLayerType());
        }
    }

    /**
     * Get layers affecting a specific chunk (sorted by order).
     *
     * TODO: For branches, also check for copied layers.
     *
     * NOTE: worldId should NOT include instance suffix (use worldId.withoutInstance()).
     *
     * @param worldId  World identifier (without instance)
     * @param chunkKey Chunk key
     * @return List of layers sorted by order
     */
    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    @Transactional(readOnly = true)
    public List<WLayer> getLayersAffectingChunk(String worldId, String chunkKey) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }
        return layerRepository.findLayersAffectingChunk(worldId, chunkKey).stream()
                .sorted(Comparator.comparingInt(WLayer::getOrder))
                .collect(Collectors.toList());
    }

    // ==================== TERRAIN LAYER OPERATIONS ====================

    /**
     * Core logic for saving terrain chunk data (without dirty marking).
     * Uses upsert to avoid DuplicateKeyException race conditions on the
     * unique index (layerDataId, chunkKey).
     */
    private WLayerTerrain saveTerrainChunkCore(
            String worldId, String layerDataId, String chunkKey, LayerChunkData data) {
        if (data == null) {
            throw new IllegalArgumentException("LayerChunkData is required");
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }
        // Normalize to base worldId (without instance suffix)
        worldId = parsedWorldId.toBaseWorldId().getId();

        // Serialize to JSON
        String json;
        try {
            json = objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize ChunkData", e);
        }

        // Find existing entity to get storageId for update (optional, not critical)
        Optional<WLayerTerrain> existingOpt =
                terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(worldId, layerDataId, chunkKey);
        String existingStorageId = existingOpt.map(WLayerTerrain::getStorageId).orElse(null);

        // Compression if enabled
        byte[] dataBytes;
        boolean compressed;
        if (compressionEnabled) {
            try (ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
                gzip.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                gzip.finish();
                dataBytes = buffer.toByteArray();
                compressed = true;
                log.debug(
                        "Layer terrain chunk compressed: layerDataId={} chunkKey={} original={} compressed={} ratio={}",
                        layerDataId,
                        chunkKey,
                        json.length(),
                        dataBytes.length,
                        String.format("%.1f%%", 100.0 * dataBytes.length / json.length()));
            } catch (Exception e) {
                throw new IllegalStateException("Failed to compress layer terrain chunk", e);
            }
        } else {
            dataBytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            compressed = false;
        }

        // Store via StorageService
        String storageId;
        try (InputStream stream = new ByteArrayInputStream(dataBytes)) {
            StorageService.StorageInfo storageInfo;
            if (existingStorageId != null) {
                storageInfo = storageService.update(STORAGE_SCHEMA, STORAGE_SCHEMA_VERSION, existingStorageId, stream);
            } else {
                storageInfo = storageService.store(
                        STORAGE_SCHEMA,
                        STORAGE_SCHEMA_VERSION,
                        worldId,
                        "layer/terrain/" + layerDataId + "/" + chunkKey,
                        stream);
            }
            storageId = storageInfo.id();
            log.debug(
                    "Terrain chunk stored: layerDataId={} chunkKey={} storageId={} size={} compressed={}",
                    layerDataId,
                    chunkKey,
                    storageId,
                    storageInfo.size(),
                    compressed);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store terrain chunk", e);
        }

        // Atomic upsert based on unique index (layerDataId + chunkKey)
        var now = java.time.Instant.now();
        var query = new Query(
                Criteria.where("layerDataId").is(layerDataId).and("chunkKey").is(chunkKey));
        var update = new org.springframework.data.mongodb.core.query.Update()
                .set("worldId", worldId)
                .set("storageId", storageId)
                .set("compressed", compressed)
                .set("updatedAt", now)
                .setOnInsert("createdAt", now);

        mongoTemplate.upsert(query, update, WLayerTerrain.class);

        // Return the saved entity
        return terrainRepository
                .findByWorldIdAndLayerDataIdAndChunkKey(worldId, layerDataId, chunkKey)
                .orElseThrow(() -> new IllegalStateException(
                        "Terrain chunk not found after upsert: layerDataId=" + layerDataId + " chunkKey=" + chunkKey));
    }

    /**
     * Save terrain chunk data and mark the chunk as dirty.
     *
     * @param worldId     World identifier
     * @param layerDataId Layer data ID
     * @param chunkKey    Chunk key
     * @param data        Layer chunk data
     * @return Saved terrain entity
     */
    @Transactional
    public WLayerTerrain saveTerrainChunk(String worldId, String layerDataId, String chunkKey, LayerChunkData data) {
        WLayerTerrain saved = saveTerrainChunkCore(worldId, layerDataId, chunkKey, data);
        dirtyChunkService.markChunkDirty(worldId, chunkKey, "terrain_layer_updated");
        return saved;
    }

    /**
     * Save terrain chunk data without marking the chunk as dirty.
     * Use for batch operations where dirty marking happens separately at the end.
     *
     * @param worldId     World identifier
     * @param layerDataId Layer data ID
     * @param chunkKey    Chunk key
     * @param data        Layer chunk data
     * @return Saved terrain entity
     */
    @Transactional
    public WLayerTerrain saveTerrainChunkSilent(
            String worldId, String layerDataId, String chunkKey, LayerChunkData data) {
        return saveTerrainChunkCore(worldId, layerDataId, chunkKey, data);
    }

    /**
     * Load terrain chunk data.
     *
     * @param layerDataId Layer data ID
     * @param chunkKey    Chunk key
     * @return Layer chunk data if found
     */
    @Transactional(readOnly = true)
    public Optional<LayerChunkData> loadTerrainChunk(String worldId, String layerDataId, String chunkKey) {
        Optional<WLayerTerrain> terrainOpt =
                terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(worldId, layerDataId, chunkKey);

        if (terrainOpt.isEmpty()) {
            return Optional.empty();
        }

        WLayerTerrain terrain = terrainOpt.get();
        if (terrain.getStorageId() == null) {
            log.warn("Terrain chunk has no storageId: layerDataId={} chunkKey={}", layerDataId, chunkKey);
            return Optional.empty();
        }

        // Load from storage
        try (InputStream inputStream = storageService.load(terrain.getStorageId())) {
            if (inputStream == null) {
                return Optional.empty();
            }
            // Decompression if needed
            // Note: If compressed field is not set in DB (legacy data), it defaults to false (uncompressed)
            if (terrain.isCompressed()) {
                try (InputStream stream = new GZIPInputStream(inputStream)) {
                    return Optional.of(objectMapper.readValue(stream, LayerChunkData.class));
                }
            }
            LayerChunkData chunkData = objectMapper.readValue(inputStream, LayerChunkData.class);
            return Optional.of(chunkData);
        } catch (Exception e) {
            log.error("Failed to load terrain chunk: layerDataId={} chunkKey={}", layerDataId, chunkKey, e);
            return Optional.empty();
        }
    }

    /**
     * Find a terrain chunk entity by world, layerDataId and chunkKey.
     * Returns the entity (not the stored block content) so callers can read
     * metadata such as storageId, compressed flag and created/updated timestamps.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerTerrain> findTerrainChunk(String worldId, String layerDataId, String chunkKey) {
        return terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(worldId, layerDataId, chunkKey);
    }

    /**
     * Core logic for deleting terrain chunk (without dirty marking).
     */
    private boolean deleteTerrainChunkCore(String worldId, String layerDataId, String chunkKey) {
        Optional<WLayerTerrain> terrainOpt =
                terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(worldId, layerDataId, chunkKey);

        if (terrainOpt.isEmpty()) {
            return false;
        }

        WLayerTerrain terrain = terrainOpt.get();

        // Delete from storage
        if (terrain.getStorageId() != null) {
            try {
                storageService.delete(terrain.getStorageId());
            } catch (Exception e) {
                log.warn("Failed to delete terrain chunk from storage: storageId={}", terrain.getStorageId(), e);
            }
        }

        // Delete entity
        terrainRepository.delete(terrain);

        log.debug("Deleted terrain chunk: layerDataId={} chunkKey={}", layerDataId, chunkKey);
        return true;
    }

    /**
     * Delete terrain chunk and mark it as dirty.
     *
     * @param worldId     World identifier
     * @param layerDataId Layer data ID
     * @param chunkKey    Chunk key
     * @return true if deleted
     */
    @Transactional
    public boolean deleteTerrainChunk(String worldId, String layerDataId, String chunkKey) {
        boolean deleted = deleteTerrainChunkCore(worldId, layerDataId, chunkKey);
        if (deleted) {
            dirtyChunkService.markChunkDirty(worldId, chunkKey, "terrain_chunk_deleted");
        }
        return deleted;
    }

    /**
     * Delete terrain chunk without marking it as dirty.
     * Use for batch operations where dirty marking happens separately at the end.
     *
     * @param worldId     World identifier
     * @param layerDataId Layer data ID
     * @param chunkKey    Chunk key
     * @return true if deleted
     */
    @Transactional
    public boolean deleteTerrainChunkSilent(String worldId, String layerDataId, String chunkKey) {
        return deleteTerrainChunkCore(worldId, layerDataId, chunkKey);
    }

    /**
     * Delete all terrain data for a layer.
     *
     * @return list of affected chunk keys that were deleted
     */
    private List<String> deleteTerrainData(String worldId, String layerDataId) {
        terrainChangeService.deleteByLayerDataId(layerDataId);
        List<WLayerTerrain> terrains = terrainRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
        for (WLayerTerrain terrain : terrains) {
            if (terrain.getStorageId() != null) {
                try {
                    storageService.delete(terrain.getStorageId());
                } catch (Exception e) {
                    log.warn("Failed to delete terrain storage: storageId={}", terrain.getStorageId(), e);
                }
            }
        }
        terrainRepository.deleteByWorldIdAndLayerDataId(worldId, layerDataId);
        log.debug("Deleted terrain data: layerDataId={} count={}", layerDataId, terrains.size());
        return terrains.stream().map(t -> t.getChunkKey()).toList();
    }

    /**
     * Find all chunk keys for a terrain layer.
     *
     * @param worldId     World identifier
     * @param layerDataId Layer data ID
     * @return List of chunk keys (format: "cx:cz")
     */
    @Transactional(readOnly = true)
    public List<String> findTerrainChunkKeys(String worldId, String layerDataId) {
        return terrainRepository.findByWorldIdAndLayerDataId(worldId, layerDataId).stream()
                .map(WLayerTerrain::getChunkKey)
                .toList();
    }

    /**
     * Find which of the given positions have a block in the terrain of a layer.
     */
    @Transactional(readOnly = true)
    public Set<de.mhus.nimbus.generated.types.Vector3Int> findTerrainPositions(
            WLayer layer, Collection<de.mhus.nimbus.generated.types.Vector3Int> positions) {
        int chunkSize = chunkSizeOf(layer.getWorldId());
        Map<String, Set<de.mhus.nimbus.generated.types.Vector3Int>> positionsByChunk = positions.stream()
                .collect(Collectors.groupingBy(position -> chunkKeyOf(position, chunkSize), Collectors.toSet()));
        Set<de.mhus.nimbus.generated.types.Vector3Int> found = new HashSet<>();
        positionsByChunk.forEach((chunkKey, wanted) -> loadTerrainChunk(
                        layer.getWorldId(), layer.getLayerDataId(), chunkKey)
                .map(LayerChunkData::getBlocks)
                .ifPresent(blocks -> blocks.stream()
                        .filter(block -> block.getBlock() != null)
                        .map(block -> block.getBlock().getPosition())
                        .filter(wanted::contains)
                        .forEach(found::add)));
        return found;
    }

    // ==================== TERRAIN GENERATION FROM MODEL ====================

    /**
     * Recreate a complete MODEL-based layer from all WLayerModel documents.
     * This method:
     * 1. Deletes all existing WLayerTerrain chunks for this layer
     * 2. Recalculates affected chunks from all WLayerModel documents
     * 3. Regenerates WLayerTerrain for each affected chunk
     * 4. Updates WLayer.affectedChunks completely
     * 5. Optionally marks chunks as dirty
     *
     * IMPORTANT: This does NOT happen automatically during DirtyChunk processing.
     * This must be called manually when a model-based layer needs complete regeneration.
     *
     * @param layerDataId       Layer data ID to recreate
     * @param markChunksDirty   If true, marks affected chunks as dirty after recreation
     * @return Number of chunks recreated, or -1 if layer not found
     */
    @Transactional
    public int recreateModelBasedLayer(String worldId, String layerDataId, boolean markChunksDirty) {
        // Get the layer by layerDataId
        Optional<WLayer> layerOpt = layerRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
        if (layerOpt.isEmpty()) {
            log.warn("Layer not found for recreation: layerDataId={}", layerDataId);
            return -1;
        }

        WLayer layer = layerOpt.get();

        // Verify it's a MODEL layer
        if (layer.getLayerType() != LayerType.MODEL) {
            log.warn("Cannot recreate non-MODEL layer: layerDataId={} type={}", layerDataId, layer.getLayerType());
            return -1;
        }

        log.info("Starting recreation of MODEL-based layer: layerDataId={} name={}", layerDataId, layer.getName());

        // Step 1: Delete all existing WLayerTerrain chunks for this layer
        var deletedChunks = deleteTerrainData(layer.getWorldId(), layerDataId);
        log.debug("Deleted existing terrain data for layer: layerDataId={}", layerDataId);

        // Step 2: Regenerate the chunks of all models
        Set<String> affectedChunks = writeModelTerrain(layer, null);

        // Step 3: Update WLayer.affectedChunks completely (replace, not merge)
        layer.setAffectedChunks(new ArrayList<>(affectedChunks));
        layer.touchUpdate();
        layerRepository.save(layer);

        log.info(
                "Recreated MODEL-based layer: layerDataId={} name={} chunks={} deleted={}",
                layerDataId,
                layer.getName(),
                affectedChunks.size(),
                deletedChunks.size());

        // Step 4: Mark chunks as dirty if requested, also those that are empty now
        if (markChunksDirty) {
            Set<String> dirtyChunks = new HashSet<>(affectedChunks);
            dirtyChunks.addAll(deletedChunks);
            dirtyChunkService.markChunksDirty(
                    layer.getWorldId(), new ArrayList<>(dirtyChunks), "model_layer_recreated");
        }

        return affectedChunks.size();
    }

    /**
     * Recreate WLayerTerrain for specific models of a MODEL-based layer after they
     * were changed, moved or rotated. Regenerates all chunks the models covered
     * before and cover now from ALL models of the layer (respecting order), so
     * nothing remains at the previous place.
     *
     * @param layerDataId Layer data ID
     * @param affectedModelIds Set of WLayerModel IDs that were modified
     * @param markChunksDirty Whether to mark chunks as dirty after regeneration
     * @return Number of regenerated chunks
     */
    @Transactional
    public int recreateTerrainForModels(
            String worldId, String layerDataId, Set<String> affectedModelIds, boolean markChunksDirty) {
        if (affectedModelIds == null || affectedModelIds.isEmpty()) {
            log.debug("No models to regenerate terrain for: layerDataId={}", layerDataId);
            return 0;
        }
        WLayer layer = findModelLayer(worldId, layerDataId).orElse(null);
        if (layer == null) {
            return 0;
        }

        int chunkSize = chunkSizeOf(layer.getWorldId());
        Set<String> chunkKeys = new HashSet<>();
        for (String modelId : affectedModelIds) {
            WLayerModel model = modelRepository.findById(modelId).orElse(null);
            if (model == null || !layerDataId.equals(model.getLayerDataId())) {
                log.warn("Model not found in layer: modelId={} layerDataId={}", modelId, layerDataId);
                continue;
            }
            chunkKeys.addAll(previousTerrainChunks(layer, model));
            for (LayerBlock block : modelResolver.resolveWorldBlocks(model)) {
                chunkKeys.add(chunkKeyOf(block, chunkSize));
            }
        }
        return regenerateModelTerrain(layer, chunkKeys, markChunksDirty);
    }

    /**
     * Regenerate the given chunks of a MODEL layer from all its models.
     */
    private int regenerateModelTerrain(WLayer layer, Set<String> chunkKeys, boolean markChunksDirty) {
        if (chunkKeys.isEmpty()) {
            log.debug("No chunks to regenerate: layerDataId={}", layer.getLayerDataId());
            return 0;
        }
        updateLayerAffectedChunks(layer, chunkKeys);
        writeModelTerrain(layer, chunkKeys);
        log.info("Regenerated terrain for MODEL layer: layer={} chunks={}", layer.getName(), chunkKeys.size());
        if (markChunksDirty) {
            dirtyChunkService.markChunksDirty(
                    layer.getWorldId(), new ArrayList<>(chunkKeys), "model_terrain_regenerated");
        }
        return chunkKeys.size();
    }

    /**
     * Write the blocks of all models of a layer into its terrain chunks. Chunks
     * without any block are deleted. Models are loaded one by one.
     *
     * @param chunkKeys chunks to write or null for all chunks covered by the models
     * @return keys of the chunks that contain blocks
     */
    private Set<String> writeModelTerrain(WLayer layer, Set<String> chunkKeys) {
        String worldId = layer.getWorldId();
        String layerDataId = layer.getLayerDataId();
        int chunkSize = chunkSizeOf(worldId);
        Map<String, Map<String, LayerBlock>> chunks = new HashMap<>();
        boolean complete = chunkKeys == null || chunkKeys.containsAll(findTerrainChunkKeys(worldId, layerDataId));

        for (String modelId : getModelIds(layerDataId)) {
            WLayerModel model = modelRepository.findById(modelId).orElse(null);
            if (model == null) {
                continue;
            }
            Set<String> modelChunks = new HashSet<>();
            for (LayerBlock block : modelResolver.resolveWorldBlocks(model)) {
                String chunkKey = chunkKeyOf(block, chunkSize);
                if (chunkKeys == null || chunkKeys.contains(chunkKey)) {
                    chunks.computeIfAbsent(chunkKey, key -> new HashMap<>())
                            .put(blockKey(block.getBlock().getPosition()), block);
                    modelChunks.add(chunkKey);
                }
            }
            rememberTerrainChunks(model, complete ? null : chunkKeys, modelChunks);
        }

        chunks.forEach((chunkKey, blocks) -> saveTerrainChunk(
                worldId,
                layerDataId,
                chunkKey,
                LayerChunkData.builder()
                        .blocks(new ArrayList<>(blocks.values()))
                        .build()));
        if (chunkKeys != null) {
            chunkKeys.stream()
                    .filter(chunkKey -> !chunks.containsKey(chunkKey))
                    .forEach(chunkKey -> deleteTerrainChunkSilent(worldId, layerDataId, chunkKey));
        }
        return chunks.keySet();
    }

    /**
     * Store which terrain chunks contain blocks of the model.
     *
     * @param writtenChunks chunks that were regenerated, null for the whole layer
     * @param modelChunks   those of them that contain blocks of the model
     */
    private void rememberTerrainChunks(WLayerModel model, Set<String> writtenChunks, Set<String> modelChunks) {
        Set<String> result = new TreeSet<>(modelChunks);
        if (writtenChunks != null) {
            if (model.getTerrainChunks() == null) {
                return; // May have blocks in other chunks, only a complete recreation knows all
            }
            model.getTerrainChunks().stream()
                    .filter(chunkKey -> !writtenChunks.contains(chunkKey))
                    .forEach(result::add);
        }
        List<String> terrainChunks = new ArrayList<>(result);
        if (!terrainChunks.equals(model.getTerrainChunks())) {
            mongoTemplate.updateFirst(
                    new Query(Criteria.where("_id").is(model.getId())),
                    new Update().set("terrainChunks", terrainChunks),
                    WLayerModel.class);
        }
    }

    /**
     * Chunks that may still contain blocks from an earlier state of the model. For
     * models stored before this was tracked every chunk of the layer may.
     */
    private Collection<String> previousTerrainChunks(WLayer layer, WLayerModel model) {
        return model.getTerrainChunks() != null
                ? model.getTerrainChunks()
                : findTerrainChunkKeys(layer.getWorldId(), layer.getLayerDataId());
    }

    private Optional<WLayer> findModelLayer(String worldId, String layerDataId) {
        Optional<WLayer> layer = layerRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
        if (layer.isEmpty()) {
            log.warn("Layer not found: worldId={} layerDataId={}", worldId, layerDataId);
        } else if (layer.get().getLayerType() != LayerType.MODEL) {
            log.warn("Layer is not a MODEL layer: worldId={} layerDataId={}", worldId, layerDataId);
            return Optional.empty();
        }
        return layer;
    }

    private int chunkSizeOf(String worldId) {
        return worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId))
                .getPublicData()
                .getChunkSize();
    }

    private static String chunkKeyOf(LayerBlock layerBlock, int chunkSize) {
        return chunkKeyOf(layerBlock.getBlock().getPosition(), chunkSize);
    }

    private static String chunkKeyOf(de.mhus.nimbus.generated.types.Vector3Int position, int chunkSize) {
        return Math.floorDiv(position.getX(), chunkSize) + ":" + Math.floorDiv(position.getZ(), chunkSize);
    }

    /**
     * Transfer a single WLayerModel into WLayerTerrain storage, including the
     * models it references. Blocks it left behind at an earlier position or
     * rotation are removed.
     *
     * IMPORTANT: This does NOT happen automatically during DirtyChunk processing.
     * This must be called manually when a model is created or updated.
     *
     * @param modelId           Model document ID to transfer
     * @param markChunksDirty   If true, marks affected chunks as dirty after transfer
     * @return Number of chunks affected, or -1 if model or layer not found
     */
    @Transactional
    public int transferModelToTerrain(String modelId, boolean markChunksDirty) {
        WLayerModel model = findModelSummaryById(modelId).orElse(null);
        if (model == null) {
            log.warn("Model not found for transfer: id={}", modelId);
            return -1;
        }
        if (findModelLayer(model.getWorldId(), model.getLayerDataId()).isEmpty()) {
            return -1;
        }
        return recreateTerrainForModels(model.getWorldId(), model.getLayerDataId(), Set.of(modelId), markChunksDirty);
    }

    /**
     * Delete a model and remove its blocks from the terrain.
     *
     * @return true if the model existed
     */
    @Transactional
    public boolean removeModel(String modelId, boolean markChunksDirty) {
        WLayerModel model = findModelSummaryById(modelId).orElse(null);
        if (model == null) {
            return false;
        }
        modelRepository.deleteById(modelId);
        findModelLayer(model.getWorldId(), model.getLayerDataId())
                .ifPresent(layer -> regenerateModelTerrain(
                        layer, new HashSet<>(previousTerrainChunks(layer, model)), markChunksDirty));
        log.info("Removed model: id={} name={}", modelId, model.getName());
        return true;
    }

    /**
     * Calculate affected chunks from model content.
     */
    private Set<String> calculateAffectedChunks(WLayerModel model) {
        Set<String> chunks = new HashSet<>();

        if (model.getContent() == null || model.getContent().isEmpty()) {
            return chunks;
        }

        var world = worldService
                .getByWorldId(model.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + model.getWorldId()));
        var chunkSize = (byte) world.getPublicData().getChunkSize();
        int mountX = model.getMountX();
        int mountZ = model.getMountZ();

        for (LayerBlock layerBlock : model.getContent()) {
            if (layerBlock.getBlock() == null || layerBlock.getBlock().getPosition() == null) {
                continue;
            }

            // Calculate world position
            int worldX = mountX + (int) layerBlock.getBlock().getPosition().getX();
            int worldZ = mountZ + (int) layerBlock.getBlock().getPosition().getZ();

            // Calculate chunk coordinates
            int cx = Math.floorDiv(worldX, chunkSize);
            int cz = Math.floorDiv(worldZ, chunkSize);

            chunks.add(cx + ":" + cz);
        }

        return chunks;
    }

    /**
     * Update WLayer.affectedChunks if new chunks are affected.
     */
    private void updateLayerAffectedChunks(WLayer layer, Set<String> newChunks) {
        if (layer.isAllChunks()) {
            // Layer affects all chunks, no need to update
            return;
        }

        Set<String> existingChunks = new HashSet<>(layer.getAffectedChunks());
        Set<String> updatedChunks = new HashSet<>(existingChunks);
        updatedChunks.addAll(newChunks);

        if (updatedChunks.size() > existingChunks.size()) {
            layer.setAffectedChunks(new ArrayList<>(updatedChunks));
            layer.touchUpdate();
            layerRepository.save(layer);
            log.debug(
                    "Updated layer affected chunks: layer={} oldCount={} newCount={}",
                    layer.getName(),
                    existingChunks.size(),
                    updatedChunks.size());
        }
    }

    /**
     * Transfer a single model's blocks to a specific terrain chunk.
     */
    private void transferModelToTerrainChunk(WLayerModel model, String layerDataId, String chunkKey) {
        // Parse chunk coordinates
        String[] parts = chunkKey.split(":");
        if (parts.length != 2) {
            log.warn("Invalid chunk key format: {}", chunkKey);
            return;
        }

        var world = worldService
                .getByWorldId(model.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + model.getWorldId()));
        var chunkSize = (byte) world.getPublicData().getChunkSize();

        int cx = Integer.parseInt(parts[0]);
        int cz = Integer.parseInt(parts[1]);

        // Calculate chunk bounds
        int chunkMinX = cx * chunkSize;
        int chunkMaxX = chunkMinX + chunkSize - 1;
        int chunkMinZ = cz * chunkSize;
        int chunkMaxZ = chunkMinZ + chunkSize - 1;

        // Load existing terrain chunk or create new one
        Optional<LayerChunkData> existingDataOpt = loadTerrainChunk(world.getWorldId(), layerDataId, chunkKey);
        Map<String, LayerBlock> blockMap = new HashMap<>();

        // Add existing blocks to map
        if (existingDataOpt.isPresent()) {
            LayerChunkData existingData = existingDataOpt.get();
            if (existingData.getBlocks() != null) {
                for (LayerBlock block : existingData.getBlocks()) {
                    if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                        String key = blockKey(block.getBlock().getPosition());
                        blockMap.put(key, block);
                    }
                }
            }
        }

        // Add/overlay model blocks that fall within chunk bounds
        int mountX = model.getMountX();
        int mountY = model.getMountY();
        int mountZ = model.getMountZ();

        for (LayerBlock layerBlock : model.getContent()) {
            if (layerBlock.getBlock() == null || layerBlock.getBlock().getPosition() == null) {
                continue;
            }

            de.mhus.nimbus.generated.types.Block relativeBlock = layerBlock.getBlock();

            // Calculate world position
            int worldX = mountX + (int) relativeBlock.getPosition().getX();
            int worldY = mountY + (int) relativeBlock.getPosition().getY();
            int worldZ = mountZ + (int) relativeBlock.getPosition().getZ();

            // Check if within chunk bounds
            if (worldX >= chunkMinX && worldX <= chunkMaxX && worldZ >= chunkMinZ && worldZ <= chunkMaxZ) {

                de.mhus.nimbus.generated.types.Vector3Int worldPos = new de.mhus.nimbus.generated.types.Vector3Int();
                worldPos.setX(worldX);
                worldPos.setY(worldY);
                worldPos.setZ(worldZ);
                String key = blockKey(worldPos);

                // Create new LayerBlock with world coordinates
                LayerBlock newLayerBlock = LayerBlock.builder()
                        .block(cloneBlockWithPosition(relativeBlock, worldPos))
                        .group(layerBlock.getGroup())
                        .metadata(layerBlock.getMetadata())
                        .build();

                blockMap.put(key, newLayerBlock);
            }
        }

        // Save terrain chunk
        LayerChunkData chunkData = LayerChunkData.builder()
                .blocks(new ArrayList<>(blockMap.values()))
                .build();

        saveTerrainChunk(model.getWorldId(), layerDataId, chunkKey, chunkData);
    }

    /**
     * Generate block key from position.
     */
    private String blockKey(de.mhus.nimbus.generated.types.Vector3Int pos) {
        return pos.getX() + ":" + pos.getY() + ":" + pos.getZ();
    }

    /**
     * Clone block with new position.
     */
    private de.mhus.nimbus.generated.types.Block cloneBlockWithPosition(
            de.mhus.nimbus.generated.types.Block source, de.mhus.nimbus.generated.types.Vector3Int newPosition) {
        try {
            String json = objectMapper.writeValueAsString(source);
            de.mhus.nimbus.generated.types.Block cloned =
                    objectMapper.readValue(json, de.mhus.nimbus.generated.types.Block.class);
            cloned.setPosition(newPosition);
            return cloned;
        } catch (Exception e) {
            log.error("Failed to clone block", e);
            // Fallback: modify original (not ideal but safe)
            source.setPosition(newPosition);
            return source;
        }
    }

    // ==================== TERRAIN IMPORT OPERATIONS ====================

    /**
     * Import model JSON directly to GROUND layer terrain chunks.
     *
     * This method allows importing large .model.json files directly into terrain chunks,
     * bypassing MongoDB's 16MB document size limit. The model is parsed in-memory and
     * distributed across terrain chunks via StorageService.
     *
     * @param worldId          World identifier
     * @param layerDataId      Layer data ID (must be GROUND type)
     * @param jsonData         JSON string from .model.json file
     * @param mountX           Mount point X coordinate
     * @param mountY           Mount point Y coordinate
     * @param mountZ           Mount point Z coordinate
     * @param markChunksDirty  Whether to mark affected chunks as dirty
     * @return Number of chunks processed
     * @throws IllegalArgumentException if layer not found, not GROUND type, or invalid JSON
     */
    @Transactional
    public int importModelToTerrain(
            String worldId,
            String layerDataId,
            String jsonData,
            int mountX,
            int mountY,
            int mountZ,
            boolean markChunksDirty) {
        // 1. Validate layer exists and is GROUND type
        Optional<WLayer> layerOpt = layerRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
        if (layerOpt.isEmpty()) {
            throw new IllegalArgumentException("Layer not found");
        }
        WLayer layer = layerOpt.get();
        if (layer.getLayerType() != LayerType.GROUND) {
            throw new IllegalArgumentException("Layer must be of type GROUND");
        }

        // 2. Parse JSON to temporary WLayerModel (in-memory only, not saved)
        WLayerModel tempModel;
        try {
            tempModel = objectMapper.readValue(jsonData, WLayerModel.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to parse JSON data: " + e.getMessage(), e);
        }

        // 3. Set mount point from parameters
        tempModel.setWorldId(worldId);
        tempModel.setLayerDataId(layerDataId);
        tempModel.setMountX(mountX);
        tempModel.setMountY(mountY);
        tempModel.setMountZ(mountZ);

        // 4. Calculate affected chunks (reuse existing method)
        Set<String> affectedChunks = calculateAffectedChunks(tempModel);
        if (affectedChunks.isEmpty()) {
            return 0;
        }

        // 5. Update WLayer.affectedChunks
        updateLayerAffectedChunks(layer, affectedChunks);

        // 6. Transfer to terrain chunks (reuse existing method)
        int chunksProcessed = 0;
        for (String chunkKey : affectedChunks) {
            try {
                transferModelToTerrainChunk(tempModel, layerDataId, chunkKey);
                chunksProcessed++;
            } catch (Exception e) {
                log.error("Failed to transfer to terrain chunk: chunkKey={}", chunkKey, e);
            }
        }

        // 7. Mark chunks dirty if requested
        if (markChunksDirty && chunksProcessed > 0) {
            dirtyChunkService.markChunksDirty(worldId, new ArrayList<>(affectedChunks), "terrain_import");
        }

        return chunksProcessed;
    }

    // ==================== MODEL LAYER OPERATIONS ====================

    /**
     * Create a new model layer document.
     *
     * NEW CONCEPT:
     * - Multiple WLayerModel documents can share the same layerDataId
     * - Each model has its own mount point and content
     * - Models are merged during chunk generation
     *
     * @param worldId     World identifier
     * @param layerDataId Layer data ID
     * @param name        Model name (optional)
     * @param title       Model title (optional)
     * @param mountX      Mount point X coordinate
     * @param mountY      Mount point Y coordinate
     * @param mountZ      Mount point Z coordinate
     * @param rotation    Rotation in 90 degree steps
     * @param order       Overlay order for this model
     * @param content     List of layer blocks with relative positions
     * @return Created model entity
     */
    @Transactional
    public WLayerModel createModel(
            String worldId,
            String layerDataId,
            String name,
            String title,
            int mountX,
            int mountY,
            int mountZ,
            int rotation,
            int order,
            List<LayerBlock> content) {
        if (content == null) {
            throw new IllegalArgumentException("Content is required");
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }
        if (Strings.isBlank(name)) {
            throw new IllegalArgumentException("name is required");
        }
        if (modelRepository.existsByLayerDataIdAndName(layerDataId, name)) {
            throw new IllegalArgumentException("Model with name '" + name + "' already exists in this layer");
        }

        WLayerModel newModel = WLayerModel.builder()
                .worldId(worldId)
                .layerDataId(layerDataId)
                .name(name)
                .title(title)
                .mountX(mountX)
                .mountY(mountY)
                .mountZ(mountZ)
                .rotation(rotation)
                .order(order)
                .content(content)
                .build();
        newModel.touchCreate();

        WLayerModel saved = recalculateAndSave(newModel);
        log.info(
                "Created model: id={} layerDataId={} name={} blocks={}",
                saved.getId(),
                layerDataId,
                name,
                content.size());

        return saved;
    }

    /**
     * Update an existing model layer document.
     *
     * @param modelId Model document ID
     * @param updater Consumer to modify the model
     * @return Updated model
     */
    @Transactional
    public Optional<WLayerModel> updateModel(String modelId, Consumer<WLayerModel> updater) {
        Optional<WLayerModel> modelOpt = modelRepository.findById(modelId);
        if (modelOpt.isEmpty()) {
            return Optional.empty();
        }

        WLayerModel model = modelOpt.get();
        updater.accept(model);
        model.touchUpdate();

        WLayerModel saved = recalculateAndSave(model);
        log.info("Updated model: id={} name={}", modelId, model.getName());

        return Optional.of(saved);
    }

    /** Moving the origin would also move the blocks of the referenced model. */
    private static void requireNoReference(WLayerModel model) {
        if (!Strings.isBlank(model.getReferenceModelId())) {
            throw new IllegalArgumentException(
                    "The center of a model with a reference cannot be adjusted: " + model.getName());
        }
    }

    /**
     * Transform a model layer by automatically adjusting the center point.
     * Calculates the average position of all blocks and shifts coordinates so this becomes the new origin.
     * mountX/Y/Z are adjusted in the opposite direction to keep world position.
     *
     * @param modelId Model identifier
     * @return Updated model with transformed coordinates
     */
    @Transactional
    public Optional<WLayerModel> autoAdjustCenter(String modelId) {
        Optional<WLayerModel> modelOpt = modelRepository.findById(modelId);
        if (modelOpt.isEmpty()) {
            log.warn("Model not found for adjustCenter: modelId={}", modelId);
            return Optional.empty();
        }

        WLayerModel model = modelOpt.get();
        requireNoReference(model);

        // Calculate center point from all blocks
        List<LayerBlock> content = model.getContent();
        if (content == null || content.isEmpty()) {
            log.warn("Model has no content to adjust: modelId={}", modelId);
            return Optional.of(model);
        }

        // Calculate average position (center)
        double sumX = 0, sumY = 0, sumZ = 0;
        int count = 0;

        for (LayerBlock block : content) {
            if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                de.mhus.nimbus.generated.types.Vector3Int pos = block.getBlock().getPosition();
                sumX += pos.getX();
                sumY += pos.getY();
                sumZ += pos.getZ();
                count++;
            }
        }

        if (count == 0) {
            log.warn("Model has no valid block positions to adjust: modelId={}", modelId);
            return Optional.of(model);
        }

        // Calculate center offset
        int offsetX = (int) Math.round(sumX / count);
        int offsetY = (int) Math.round(sumY / count);
        int offsetZ = (int) Math.round(sumZ / count);

        log.info("Adjusting center for model: modelId={} offset=({},{},{})", modelId, offsetX, offsetY, offsetZ);

        // Shift all block coordinates
        for (LayerBlock block : content) {
            if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                de.mhus.nimbus.generated.types.Vector3Int pos = block.getBlock().getPosition();
                pos.setX(pos.getX() - offsetX);
                pos.setY(pos.getY() - offsetY);
                pos.setZ(pos.getZ() - offsetZ);
            }
        }

        // Adjust mount point in opposite direction to keep world position
        var mount = ModelTransform.of(model)
                .toWorld(de.mhus.nimbus.generated.types.Vector3Int.builder()
                        .x(offsetX)
                        .y(offsetY)
                        .z(offsetZ)
                        .build());
        model.setMountX(mount.getX());
        model.setMountY(mount.getY());
        model.setMountZ(mount.getZ());

        model.touchUpdate();
        WLayerModel saved = recalculateAndSave(model);

        log.info(
                "Auto-adjusted center for model: modelId={} newMount=({},{},{})",
                modelId,
                saved.getMountX(),
                saved.getMountY(),
                saved.getMountZ());

        return Optional.of(saved);
    }

    /**
     * Transform a model layer by manually adjusting the center point.
     * Shifts all block coordinates by the specified offset and adjusts mountX/Y/Z in opposite direction.
     * The model remains at the same world position but with a transformed origin.
     *
     * @param modelId Model identifier
     * @param offsetX X offset to shift blocks (will be subtracted from block positions)
     * @param offsetY Y offset to shift blocks (will be subtracted from block positions)
     * @param offsetZ Z offset to shift blocks (will be subtracted from block positions)
     * @return Updated model with transformed coordinates
     */
    @Transactional
    public Optional<WLayerModel> manualAdjustCenter(String modelId, int offsetX, int offsetY, int offsetZ) {
        Optional<WLayerModel> modelOpt = modelRepository.findById(modelId);
        if (modelOpt.isEmpty()) {
            log.warn("Model not found for manual adjustCenter: modelId={}", modelId);
            return Optional.empty();
        }

        WLayerModel model = modelOpt.get();
        requireNoReference(model);

        List<LayerBlock> content = model.getContent();
        if (content == null || content.isEmpty()) {
            log.warn("Model has no content to adjust: modelId={}", modelId);
            return Optional.of(model);
        }

        log.info("Manual adjust center for model: modelId={} offset=({},{},{})", modelId, offsetX, offsetY, offsetZ);

        // Shift all block coordinates
        for (LayerBlock block : content) {
            if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                de.mhus.nimbus.generated.types.Vector3Int pos = block.getBlock().getPosition();
                pos.setX(pos.getX() - offsetX);
                pos.setY(pos.getY() - offsetY);
                pos.setZ(pos.getZ() - offsetZ);
            }
        }

        // Adjust mount point in opposite direction to keep world position
        var mount = ModelTransform.of(model)
                .toWorld(de.mhus.nimbus.generated.types.Vector3Int.builder()
                        .x(offsetX)
                        .y(offsetY)
                        .z(offsetZ)
                        .build());
        model.setMountX(mount.getX());
        model.setMountY(mount.getY());
        model.setMountZ(mount.getZ());

        model.touchUpdate();
        WLayerModel saved = recalculateAndSave(model);

        log.info(
                "Manual adjusted center for model: modelId={} newMount=({},{},{})",
                modelId,
                saved.getMountX(),
                saved.getMountY(),
                saved.getMountZ());

        return Optional.of(saved);
    }

    /**
     * Transform a model layer by moving all blocks.
     * Shifts all block coordinates by the specified offset.
     * Unlike adjust center methods, the mount point is NOT changed.
     *
     * @param modelId Model identifier
     * @param offsetX X offset to move blocks
     * @param offsetY Y offset to move blocks
     * @param offsetZ Z offset to move blocks
     * @return Updated model with transformed coordinates
     */
    @Transactional
    public Optional<WLayerModel> transformMove(String modelId, int offsetX, int offsetY, int offsetZ) {
        Optional<WLayerModel> modelOpt = modelRepository.findById(modelId);
        if (modelOpt.isEmpty()) {
            log.warn("Model not found for transformMove: modelId={}", modelId);
            return Optional.empty();
        }

        WLayerModel model = modelOpt.get();

        List<LayerBlock> content = model.getContent();
        if (content == null || content.isEmpty()) {
            log.warn("Model has no content to move: modelId={}", modelId);
            return Optional.of(model);
        }

        log.info("Transform move for model: modelId={} offset=({},{},{})", modelId, offsetX, offsetY, offsetZ);

        // Shift all block coordinates
        for (LayerBlock block : content) {
            if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                de.mhus.nimbus.generated.types.Vector3Int pos = block.getBlock().getPosition();
                pos.setX(pos.getX() + offsetX);
                pos.setY(pos.getY() + offsetY);
                pos.setZ(pos.getZ() + offsetZ);
            }
        }

        // Mount point stays the same
        model.touchUpdate();
        WLayerModel saved = recalculateAndSave(model);

        log.info("Transform moved model: modelId={} offset=({},{},{})", modelId, offsetX, offsetY, offsetZ);

        return Optional.of(saved);
    }

    /**
     * Copy a model layer to another layer (possibly in different world).
     * Creates a complete copy of the WLayerModel with new worldId, layerDataId, and optional new name.
     *
     * @param sourceModelId Source model identifier
     * @param targetLayerId Target layer identifier (must be MODEL type)
     * @param newName Optional new name for the copied model (null keeps original)
     * @return Created model copy
     */
    @Transactional
    public Optional<WLayerModel> copyModel(String sourceModelId, String targetLayerId, String newName) {
        // Load source model
        Optional<WLayerModel> sourceOpt = modelRepository.findById(sourceModelId);
        if (sourceOpt.isEmpty()) {
            log.warn("Source model not found for copy: modelId={}", sourceModelId);
            return Optional.empty();
        }

        // Load target layer
        Optional<WLayer> targetLayerOpt = layerRepository.findById(targetLayerId);
        if (targetLayerOpt.isEmpty()) {
            log.warn("Target layer not found for copy: layerId={}", targetLayerId);
            return Optional.empty();
        }

        WLayer targetLayer = targetLayerOpt.get();
        if (targetLayer.getLayerType() != LayerType.MODEL) {
            log.warn("Target layer is not MODEL type: layerId={} type={}", targetLayerId, targetLayer.getLayerType());
            throw new IllegalArgumentException("Target layer must be MODEL type");
        }

        WLayerModel source = sourceOpt.get();
        String copyName = newName != null ? newName : source.getName();
        if (modelRepository.existsByLayerDataIdAndName(targetLayer.getLayerDataId(), copyName)) {
            throw new IllegalArgumentException("Model with name '" + copyName + "' already exists in target layer");
        }

        // Create copy with new worldId and layerDataId from target layer
        WLayerModel copy = WLayerModel.builder()
                .worldId(targetLayer.getWorldId())
                .name(copyName)
                .title(source.getTitle())
                .layerDataId(targetLayer.getLayerDataId())
                .mountX(source.getMountX())
                .mountY(source.getMountY())
                .mountZ(source.getMountZ())
                .rotation(source.getRotation())
                .referenceModelId(source.getReferenceModelId())
                .order(source.getOrder())
                .content(new ArrayList<>(source.getContent())) // Deep copy of content list
                .groups(new HashMap<>(source.getGroups())) // Copy of groups map
                .build();

        copy.touchCreate();
        WLayerModel saved = recalculateAndSave(copy);

        log.info(
                "Copied model: sourceId={} targetLayerId={} newId={} newName={}",
                sourceModelId,
                targetLayerId,
                saved.getId(),
                saved.getName());

        return Optional.of(saved);
    }

    /**
     * Save model layer content (deprecated - use createModel or updateModel).
     *
     * @deprecated This method assumes 1:1 relationship. Use createModel for new concept.
     */
    @Deprecated
    @Transactional
    public WLayerModel saveModel(String worldId, String layerDataId, List<LayerBlock> content) {
        if (content == null) {
            throw new IllegalArgumentException("Content is required");
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }

        // Find or create entity (old behavior - only one model per layerDataId)
        WLayerModel entity = modelRepository.findFirstByLayerDataId(layerDataId).orElseGet(() -> {
            WLayerModel newEntity = WLayerModel.builder()
                    .worldId(worldId)
                    .layerDataId(layerDataId)
                    .build();
            newEntity.touchCreate();
            return newEntity;
        });

        entity.setContent(content);
        entity.touchUpdate();

        WLayerModel saved = recalculateAndSave(entity);
        log.info("Saved model: layerDataId={} blocks={}", layerDataId, content.size());

        return saved;
    }

    /**
     * Get model IDs for a layerDataId.
     * Uses MongoDB projection to avoid loading the heavy content field.
     */
    @Transactional(readOnly = true)
    public List<String> getModelIds(String layerDataId) {
        Query query = new Query(Criteria.where("layerDataId").is(layerDataId));
        query.fields().include("_id");
        query.with(org.springframework.data.domain.Sort.by("order"));
        return mongoTemplate.find(query, WLayerModel.class).stream()
                .map(WLayerModel::getId)
                .collect(Collectors.toList());
    }

    /**
     * List model summaries for a layerDataId (without content/blocks data).
     * Returns all metadata fields but excludes the heavy content list.
     * Sorted by order field.
     */
    @Transactional(readOnly = true)
    public List<WLayerModel> listModelSummaries(String layerDataId) {
        Query query = new Query(Criteria.where("layerDataId").is(layerDataId));
        query.fields().exclude("content");
        query.with(org.springframework.data.domain.Sort.by("order"));
        return mongoTemplate.find(query, WLayerModel.class);
    }

    /**
     * Find a single model by ID without loading the content field.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerModel> findModelSummaryById(String modelId) {
        Query query = new Query(Criteria.where("_id").is(modelId));
        query.fields().exclude("content");
        WLayerModel result = mongoTemplate.findOne(query, WLayerModel.class);
        return Optional.ofNullable(result);
    }

    /**
     * Save a model entity.
     * For new models (id == null), checks that no duplicate name exists in the same layer.
     */
    @Transactional
    public WLayerModel saveModel(WLayerModel model) {
        if (model.getId() == null
                && !Strings.isBlank(model.getName())
                && modelRepository.existsByLayerDataIdAndName(model.getLayerDataId(), model.getName())) {
            throw new IllegalArgumentException(
                    "Model with name '" + model.getName() + "' already exists in this layer");
        }
        return recalculateAndSave(model);
    }

    /**
     * Recalculate sizeX/sizeY/sizeZ from actual block positions and save.
     * Ensures dimensions always reflect the real block extent, not potentially inflated
     * values from schematic bounding boxes.
     */
    private WLayerModel recalculateAndSave(WLayerModel model) {
        if (model.getId() == null) {
            model.setTerrainChunks(new ArrayList<>()); // new models are not in the terrain yet
        }
        List<LayerBlock> content = model.getContent();
        if (content != null && !content.isEmpty()) {
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            int count = 0;

            for (LayerBlock block : content) {
                if (block.getBlock() != null && block.getBlock().getPosition() != null) {
                    de.mhus.nimbus.generated.types.Vector3Int pos =
                            block.getBlock().getPosition();
                    minX = Math.min(minX, pos.getX());
                    maxX = Math.max(maxX, pos.getX());
                    minY = Math.min(minY, pos.getY());
                    maxY = Math.max(maxY, pos.getY());
                    minZ = Math.min(minZ, pos.getZ());
                    maxZ = Math.max(maxZ, pos.getZ());
                    count++;
                }
            }

            if (count > 0) {
                model.setSizeX(maxX - minX + 1);
                model.setSizeY(maxY - minY + 1);
                model.setSizeZ(maxZ - minZ + 1);
            }
        }
        return modelRepository.save(model);
    }

    /**
     * Count models for a layerDataId.
     */
    @Transactional(readOnly = true)
    public long countModels(String layerDataId) {
        return modelRepository.countByLayerDataId(layerDataId);
    }

    /**
     * Load single model layer content (deprecated).
     *
     * @deprecated Returns only the first model. Use getModelIds + loadModelById for new concept.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerModel> loadModelByMongoId(String modelId) {
        return modelRepository.findById(modelId);
    }

    /**
     * Load a specific model by its document ID.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerModel> loadModelById(String modelId) {
        return modelRepository.findById(modelId);
    }

    /**
     * Find the first model (full content) for a layerDataId.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerModel> findFirstModelByLayerDataId(String layerDataId) {
        return modelRepository.findFirstByLayerDataId(layerDataId);
    }

    /**
     * Find all models (full content) for a layerDataId, ordered by order.
     */
    @Transactional(readOnly = true)
    public List<WLayerModel> findModelsByLayerDataId(String layerDataId) {
        return modelRepository.findByLayerDataIdOrderByOrder(layerDataId);
    }

    /**
     * Find a model (full content) by layerDataId and name.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerModel> findModelByLayerDataIdAndName(String layerDataId, String name) {
        return modelRepository.findByLayerDataIdAndName(layerDataId, name);
    }

    /**
     * Check whether a model with the given layerDataId and name exists.
     */
    @Transactional(readOnly = true)
    public boolean existsModelByLayerDataIdAndName(String layerDataId, String name) {
        return modelRepository.existsByLayerDataIdAndName(layerDataId, name);
    }

    /**
     * Find a model summary (without content) by layerDataId and model name.
     */
    @Transactional(readOnly = true)
    public Optional<WLayerModel> findModelSummaryByLayerDataIdAndName(String layerDataId, String name) {
        Query query = new Query(
                Criteria.where("layerDataId").is(layerDataId).and("name").is(name));
        query.fields().exclude("content");
        return Optional.ofNullable(mongoTemplate.findOne(query, WLayerModel.class));
    }

    /**
     * Delete a specific model document.
     *
     * @param modelId Model document ID
     * @return True if deleted
     */
    @Transactional
    public boolean deleteModelById(String modelId) {
        if (!modelRepository.existsById(modelId)) {
            return false;
        }

        modelRepository.deleteById(modelId);
        log.debug("Deleted model: id={}", modelId);
        return true;
    }

    /**
     * Delete all model documents for a layerDataId.
     */
    @Transactional
    public boolean deleteModel(String layerDataId) {
        long count = modelRepository.countByLayerDataId(layerDataId);
        if (count == 0) {
            return false;
        }

        modelRepository.deleteByLayerDataId(layerDataId);
        log.debug("Deleted {} models: layerDataId={}", count, layerDataId);
        return true;
    }

    /**
     * Get all block positions from all models in a layer.
     * Returns world coordinates (mount point + relative position).
     *
     * @param layerDataId Layer data ID
     * @return List of block positions as int arrays [x, y, z]
     */
    @Transactional(readOnly = true)
    public List<int[]> getModelBlockPositions(String layerDataId) {
        List<WLayerModel> models = modelRepository.findByLayerDataIdOrderByOrder(layerDataId);
        if (models.isEmpty()) {
            return List.of();
        }

        List<int[]> positions = new ArrayList<>();
        for (WLayerModel model : models) {
            model.getBlockPositions().forEach(positions::add);
        }

        return positions;
    }

    /**
     * Result object for block origin lookup.
     */
    public record BlockOrigin(
            WLayer layer,
            WLayerTerrain terrain,
            WLayerModel model, // Optional - only for MODEL layers
            LayerBlock layerBlock // The actual block data from the layer
            ) {}

    /**
     * Find the origin of a block at a specific position.
     * Uses WChunkInfo for fast lookup when available, falls back to deep search.
     *
     * @param worldId World identifier
     * @param x       Block X coordinate
     * @param y       Block Y coordinate
     * @param z       Block Z coordinate
     * @param epoch   Epoch the block is seen in, null for the first one that has something there
     * @return BlockOrigin with layer, terrain, and optional model, or null if not found
     */
    @Transactional(readOnly = true)
    public BlockOrigin findBlockOrigin(String worldId, int x, int y, int z, Integer epoch) {
        // Try fast lookup via WChunkInfo
        var world = worldService.getByWorldId(worldId).orElse(null);
        if (world != null) {
            var chunkSize = (byte) world.getPublicData().getChunkSize();
            int cx = Math.floorDiv(x, chunkSize);
            int cz = Math.floorDiv(z, chunkSize);
            String chunkKey = cx + ":" + cz;
            String coord = x + "," + y + "," + z;

            WorldId wid = WorldId.of(worldId).orElseThrow();
            var infoOpt = epoch == null
                    ? chunkService.getChunkInfo(wid, chunkKey)
                    : chunkService.getChunkInfo(wid, chunkKey, epoch);
            if (infoOpt.isPresent()) {
                var info = infoOpt.get();
                String layerEntry =
                        info.getBlockLayers() != null ? info.getBlockLayers().get(coord) : null;
                if (layerEntry != null) {
                    BlockOrigin origin = resolveBlockOriginFromInfo(
                            worldId,
                            chunkKey,
                            x,
                            y,
                            z,
                            layerEntry,
                            info.getBlockGroups() != null
                                    ? info.getBlockGroups().get(coord)
                                    : null);
                    if (origin != null) {
                        return origin;
                    }
                    // layerEntry exists but resolve failed — fall through to deep search
                    log.debug(
                            "Fast lookup failed for block at ({},{},{}) layerEntry={}, falling back to deep search",
                            x,
                            y,
                            z,
                            layerEntry);
                }
                // coord not in blockLayers — block not found
                if (info.getBlockLayers() != null && !info.getBlockLayers().isEmpty()) {
                    return null; // WChunkInfo exists and is populated, block simply not there
                }
            }
        }

        // Fallback: deep search
        return findBlockOriginDeepSearch(worldId, x, y, z, epoch);
    }

    /**
     * Resolve a BlockOrigin from WChunkInfo layer entry.
     * Layer entry is either "layerName" (terrain) or "layerName:modelName" (model).
     */
    private BlockOrigin resolveBlockOriginFromInfo(
            String worldId, String chunkKey, int x, int y, int z, String layerEntry, String group) {
        String layerName;
        String modelName = null;

        int colonIdx = layerEntry.indexOf(':');
        if (colonIdx >= 0) {
            layerName = layerEntry.substring(0, colonIdx);
            modelName = layerEntry.substring(colonIdx + 1);
        } else {
            layerName = layerEntry;
        }

        // Find layer by name
        WLayer layer = findByWorldIdAndName(worldId, layerName).orElse(null);
        if (layer == null) {
            return null;
        }

        // Load terrain
        WLayerTerrain terrain = terrainRepository
                .findByWorldIdAndLayerDataIdAndChunkKey(worldId, layer.getLayerDataId(), chunkKey)
                .orElse(null);

        // Find the LayerBlock in terrain data
        LayerBlock foundBlock = null;
        if (terrain != null) {
            var chunkDataOpt = loadTerrainChunk(worldId, layer.getLayerDataId(), chunkKey);
            if (chunkDataOpt.isPresent() && chunkDataOpt.get().getBlocks() != null) {
                for (LayerBlock lb : chunkDataOpt.get().getBlocks()) {
                    if (lb.getBlock() == null || lb.getBlock().getPosition() == null) continue;
                    var pos = lb.getBlock().getPosition();
                    if (pos.getX() == x && pos.getY() == y && pos.getZ() == z) {
                        foundBlock = lb;
                        break;
                    }
                }
            }
        }

        // For MODEL layers: load the specific model
        WLayerModel sourceModel = null;
        if (modelName != null) {
            sourceModel = modelRepository
                    .findByLayerDataIdAndName(layer.getLayerDataId(), modelName)
                    .orElse(null);
            if (sourceModel != null && foundBlock == null) {
                foundBlock = findLayerBlockInModel(sourceModel, x, y, z);
            }
        }

        if (foundBlock == null) {
            return null;
        }
        if (sourceModel == null && layer.getLayerType() == LayerType.MODEL) {
            // Chunks made of the merged terrain only know the layer
            sourceModel = findModelForBlock(layer.getLayerDataId(), x, y, z);
        }

        return new BlockOrigin(layer, terrain, sourceModel, foundBlock);
    }

    /**
     * Deep search for the origin of a block at a specific position.
     * Searches backwards through layers (by order descending) to find which layer
     * defines the block at this position.
     *
     * IMPORTANT: Does not load all WLayerModel documents at once to prevent memory overflow.
     * Loads models one by one when checking MODEL layers.
     *
     * @param worldId World identifier
     * @param x       Block X coordinate
     * @param y       Block Y coordinate
     * @param z       Block Z coordinate
     * @param epoch   Epoch the block is seen in, null for all
     * @return BlockOrigin with layer, terrain, and optional model, or null if not found
     */
    @Transactional(readOnly = true)
    public BlockOrigin findBlockOriginDeepSearch(String worldId, int x, int y, int z, Integer epoch) {
        // Calculate chunk key
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            throw new IllegalArgumentException("Cannot create layer for player instance worldId");
        }
        var world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        var chunkSize = (byte) world.getPublicData().getChunkSize();
        int cx = Math.floorDiv(x, chunkSize);
        int cz = Math.floorDiv(z, chunkSize);
        String chunkKey = cx + ":" + cz;

        // Get all layers affecting this chunk, sorted by order
        List<WLayer> layers = epoch == null
                ? getLayersAffectingChunk(worldId, chunkKey)
                : getLayersAffectingChunk(worldId, chunkKey, epoch);

        // Search backwards (highest order first = top layer first)
        for (int i = layers.size() - 1; i >= 0; i--) {
            WLayer layer = layers.get(i);

            if (!layer.isEnabled()) {
                continue;
            }

            // Load terrain chunk
            Optional<WLayerTerrain> terrainOpt =
                    terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(worldId, layer.getLayerDataId(), chunkKey);

            if (terrainOpt.isEmpty()) {
                // For MODEL layers without terrain: Search directly in models
                if (layer.getLayerType() == LayerType.MODEL) {
                    WLayerModel sourceModel = findModelForBlock(layer.getLayerDataId(), x, y, z);
                    if (sourceModel != null) {
                        // Found in model, but no terrain entry yet
                        // Find the LayerBlock with this position
                        LayerBlock foundBlock = findLayerBlockInModel(sourceModel, x, y, z);
                        if (foundBlock != null) {
                            log.debug(
                                    "Block found in model but not in terrain: layerDataId={} pos=({},{},{})",
                                    layer.getLayerDataId(),
                                    x,
                                    y,
                                    z);
                            // Return with null terrain to indicate model-only source
                            return new BlockOrigin(layer, null, sourceModel, foundBlock);
                        }
                    }
                }
                continue;
            }

            WLayerTerrain terrain = terrainOpt.get();

            // Load terrain data from storage
            Optional<LayerChunkData> chunkDataOpt = loadTerrainChunk(worldId, layer.getLayerDataId(), chunkKey);
            if (chunkDataOpt.isEmpty()) {
                continue;
            }

            LayerChunkData chunkData = chunkDataOpt.get();

            // Search for block at position in terrain data
            if (chunkData.getBlocks() != null) {
                for (LayerBlock layerBlock : chunkData.getBlocks()) {
                    if (layerBlock.getBlock() == null || layerBlock.getBlock().getPosition() == null) {
                        continue;
                    }

                    de.mhus.nimbus.generated.types.Vector3Int pos =
                            layerBlock.getBlock().getPosition();
                    if (pos.getX() == x && pos.getY() == y && pos.getZ() == z) {
                        // Found block at this position

                        // For MODEL layers: Find which model contains this block
                        WLayerModel sourceModel = null;
                        if (layer.getLayerType() == LayerType.MODEL) {
                            sourceModel = findModelForBlock(layer.getLayerDataId(), x, y, z);
                        }

                        return new BlockOrigin(layer, terrain, sourceModel, layerBlock);
                    }
                }
            }
        }

        // Block not found in any layer
        return null;
    }

    /**
     * Find which WLayerModel contains a block at the given world coordinates.
     * Loads models one by one to prevent memory overflow.
     * Takes rotation into account when calculating world coordinates.
     *
     * @param layerDataId Layer data ID
     * @param worldX      World X coordinate
     * @param worldY      World Y coordinate
     * @param worldZ      World Z coordinate
     * @return WLayerModel containing this block, or null if not found
     */
    private WLayerModel findModelForBlock(String layerDataId, int worldX, int worldY, int worldZ) {
        // Get model IDs (lightweight - only IDs, not full documents)
        List<String> modelIds = getModelIds(layerDataId);

        // Search through models one by one (reverse order - highest first)
        for (int i = modelIds.size() - 1; i >= 0; i--) {
            String modelId = modelIds.get(i);

            // Load single model
            Optional<WLayerModel> modelOpt = loadModelById(modelId);
            if (modelOpt.isEmpty()) {
                continue;
            }

            WLayerModel model = modelOpt.get();

            // Check if this model contains the block at world coordinates
            if (findLayerBlockInModel(model, worldX, worldY, worldZ) != null) {
                return model;
            }
        }

        return null;
    }

    /**
     * Find the LayerBlock in a model or the models it references at given world
     * coordinates.
     *
     * @return LayerBlock in model coordinates if found, null otherwise
     */
    private LayerBlock findLayerBlockInModel(WLayerModel model, int worldX, int worldY, int worldZ) {
        return modelResolver.findBlock(model, worldX, worldY, worldZ).orElse(null);
    }

    // ==================== HEX GRID OPERATIONS ====================

    /**
     * Clear all terrain data for a layer within a hex grid area.
     * Chunks fully inside the hex are deleted entirely.
     * Chunks partially overlapping are filtered to keep only blocks outside the hex.
     * Does NOT mark chunks as dirty (use markHexGridDirty separately).
     *
     * @param worldId World identifier
     * @param layer   The layer to clear terrain from
     * @param hexGrid The hex grid defining the area to clear
     * @return Set of chunk keys that were affected
     */
    public Set<String> clearTerrainInHexGrid(String worldId, WLayer layer, WHexGrid hexGrid) {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));

        int chunkSize = world.getPublicData().getChunkSize();
        int gridSize = world.getPublicData().getHexGridSize();

        HexVector2 hexPos = hexGrid.getPublicData().getPosition();
        int[] hexCenter = HexMathUtil.hexToCartesian(hexPos, gridSize);
        int hexCenterX = hexCenter[0];
        int hexCenterZ = hexCenter[1];

        Set<String> affectedChunkKeys = hexGrid.getAffectedChunkKeys(world);
        Set<String> clearedChunkKeys = new HashSet<>();

        for (String chunkKey : affectedChunkKeys) {
            String[] parts = chunkKey.split(":");
            if (parts.length != 2) continue;

            int cx = Integer.parseInt(parts[0]);
            int cz = Integer.parseInt(parts[1]);

            // Test all 4 corners of the chunk
            int minX = cx * chunkSize;
            int maxX = (cx + 1) * chunkSize - 1;
            int minZ = cz * chunkSize;
            int maxZ = (cz + 1) * chunkSize - 1;

            boolean c1 = HexMathUtil.isPointInHex(minX, minZ, hexCenterX, hexCenterZ, gridSize);
            boolean c2 = HexMathUtil.isPointInHex(maxX, minZ, hexCenterX, hexCenterZ, gridSize);
            boolean c3 = HexMathUtil.isPointInHex(minX, maxZ, hexCenterX, hexCenterZ, gridSize);
            boolean c4 = HexMathUtil.isPointInHex(maxX, maxZ, hexCenterX, hexCenterZ, gridSize);

            if (c1 && c2 && c3 && c4) {
                // Entire chunk inside hex → delete whole chunk
                deleteTerrainChunkCore(worldId, layer.getLayerDataId(), chunkKey);
                clearedChunkKeys.add(chunkKey);
            } else {
                // Partial overlap or hex crosses through chunk → filter blocks
                boolean changed = clearPartialChunkInHex(
                        worldId, layer.getLayerDataId(), chunkKey, hexCenterX, hexCenterZ, gridSize);
                if (changed) {
                    clearedChunkKeys.add(chunkKey);
                }
            }
        }

        log.debug(
                "Cleared terrain in hex grid: worldId={} layer={} hexPos={} clearedChunks={}",
                worldId,
                layer.getName(),
                hexGrid.getPosition(),
                clearedChunkKeys.size());
        return clearedChunkKeys;
    }

    /**
     * Filter blocks in a terrain chunk, keeping only blocks outside the hex area.
     *
     * @return true if the chunk was modified
     */
    private boolean clearPartialChunkInHex(
            String worldId, String layerDataId, String chunkKey, int hexCenterX, int hexCenterZ, int gridSize) {
        Optional<LayerChunkData> chunkDataOpt = loadTerrainChunk(worldId, layerDataId, chunkKey);
        if (chunkDataOpt.isEmpty()) return false;

        LayerChunkData chunkData = chunkDataOpt.get();
        if (chunkData.getBlocks() == null || chunkData.getBlocks().isEmpty()) return false;

        int originalSize = chunkData.getBlocks().size();

        // Keep only blocks that are NOT inside the hex
        List<LayerBlock> remaining = chunkData.getBlocks().stream()
                .filter(block -> {
                    if (block.getBlock() == null || block.getBlock().getPosition() == null) return true;
                    var pos = block.getBlock().getPosition();
                    return !HexMathUtil.isPointInHex(pos.getX(), pos.getZ(), hexCenterX, hexCenterZ, gridSize);
                })
                .collect(Collectors.toList());

        if (remaining.size() == originalSize) {
            return false; // Nothing changed
        }

        if (remaining.isEmpty()) {
            // All blocks were inside hex → delete chunk
            deleteTerrainChunkCore(worldId, layerDataId, chunkKey);
        } else {
            // Save filtered chunk
            LayerChunkData filtered = LayerChunkData.builder().blocks(remaining).build();
            saveTerrainChunkCore(worldId, layerDataId, chunkKey, filtered);
        }
        return true;
    }

    /**
     * Mark all chunks affected by a hex grid as dirty.
     *
     * @param worldId World identifier
     * @param hexGrid The hex grid whose chunks should be marked dirty
     */
    public void markHexGridDirty(String worldId, WHexGrid hexGrid) {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        Set<String> chunkKeys = hexGrid.getAffectedChunkKeys(world);
        if (!chunkKeys.isEmpty()) {
            dirtyChunkService.markChunksDirty(worldId, new ArrayList<>(chunkKeys), "hex_grid_regenerated");
        }
    }

    // ==================== HELPER METHODS ====================

    /**
     * Mark affected chunks as dirty when layer changes.
     */
    private void markAffectedChunksDirty(WLayer layer, String reason) {
        if (layer.isAllChunks()) {
            // All chunks affected - warn about performance
            log.warn(
                    "Layer affects all chunks, consider full world regeneration: layer={} world={}",
                    layer.getName(),
                    layer.getWorldId());
            // TODO: Implement strategy for marking all chunks dirty
            // Option 1: Mark all existing WChunks dirty
            // Option 2: Set flag in WWorld for full regeneration
        } else {
            dirtyChunkService.markChunksDirty(layer.getWorldId(), layer.getAffectedChunks(), reason);
        }
    }

    /**
     * Creates default layers for a new world.
     * Creates three ground layers:
     * - 'ground' (order 10, baseGround=true)
     * - 'terrain' (order 20, baseGround=true)
     * - 'flora' (order 30)
     *
     * All layers have allChunks=true and enabled=true.
     *
     * @param worldId World identifier (without instance)
     */
    @Transactional
    public void createDefaultLayers(String worldId) {
        log.info("Creating default layers for world: {}", worldId);

        try {
            // Layer 1: ground (order 10, baseGround=true)
            createLayer(worldId, "ground", LayerType.GROUND, 10, true, null, true);
            log.debug("Created default layer 'ground' for world {}", worldId);

            // Layer 2: terrain (order 20, baseGround=true)
            createLayer(worldId, "terrain", LayerType.GROUND, 20, true, null, true);
            log.debug("Created default layer 'terrain' for world {}", worldId);

            // Layer 3: flora (order 30, baseGround=false)
            createLayer(worldId, "flora", LayerType.GROUND, 30, true, null, false);
            log.debug("Created default layer 'flora' for world {}", worldId);

            log.info("Successfully created default layers for world: {}", worldId);
        } catch (Exception e) {
            log.error("Failed to create default layers for world {}: {}", worldId, e.getMessage(), e);
            throw new RuntimeException("Failed to create default layers for world " + worldId, e);
        }
    }

    /**
     * Find all distinct storageIds for a given world from WLayerTerrain.
     * Returns a list of unique storageId values from WLayerTerrain documents.
     *
     * @param worldId World identifier
     * @return List of distinct storageIds (excludes null values)
     */
    @Override
    public List<String> findDistinctStorageIds(WorldId worldId) {
        var lookupWorld = worldId.toBaseWorldId();
        var query = new Query(Criteria.where("worldId").is(lookupWorld.getId()));
        return mongoTemplate.findDistinct(query, "storageId", WLayerTerrain.class, String.class);
    }

    /**
     * Find all distinct chunk keys for a given terrain layer.
     * Uses MongoDB's distinct query to directly retrieve chunkKey values.
     *
     * @param layerDataId Layer data ID
     * @return List of distinct chunk keys (excludes null values)
     */
    @Transactional(readOnly = true)
    public List<String> findChunkKeysByLayerDataId(String layerDataId) {
        Query query = new Query(Criteria.where("layerDataId").is(layerDataId));
        return mongoTemplate.findDistinct(query, "chunkKey", WLayerTerrain.class, String.class);
    }

    /**
     * Count terrain chunks for a layer.
     */
    @Transactional(readOnly = true)
    public long countTerrainChunks(String worldId, String layerDataId) {
        return terrainRepository.countByWorldIdAndLayerDataId(worldId, layerDataId);
    }

    // ==================== WORLD-LEVEL BULK OPERATIONS ====================

    /**
     * Delete ALL layers of a world, including their associated layer-type data
     * (WLayerModel for MODEL layers, WLayerTerrain plus external storage for
     * GROUND layers). Owner-level bulk operation so callers do not touch the
     * WLayer/WLayerModel/WLayerTerrain repositories directly (data ownership).
     *
     * @param worldId World identifier (used as-is, no instance normalization)
     * @return number of deleted layers
     */
    @Transactional
    public int deleteByWorldId(String worldId) {
        log.info("Deleting layers for world {}", worldId);

        List<WLayer> layers = layerRepository.findByWorldIdOrderByOrderAsc(worldId);
        log.info("Found {} layers in world {}", layers.size(), worldId);

        int layerCount = 0;
        int modelCount = 0;
        int terrainCount = 0;
        int storageCount = 0;

        for (WLayer layer : layers) {
            String layerDataId = layer.getLayerDataId();

            // Delete layer-specific data based on type
            if (layer.getLayerType() == LayerType.MODEL) {
                // Delete WLayerModel entities
                List<WLayerModel> models = modelRepository.findByLayerDataIdOrderByOrder(layerDataId);
                log.debug("Deleting {} model entities for layer {}", models.size(), layer.getName());

                modelRepository.deleteAll(models);
                modelChangeService.deleteByLayerDataId(layerDataId);
                modelCount += models.size();

            } else if (layer.getLayerType() == LayerType.GROUND) {
                // Delete WLayerTerrain entities
                List<WLayerTerrain> terrains = terrainRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
                log.debug("Deleting {} terrain chunks for layer {}", terrains.size(), layer.getName());

                for (WLayerTerrain terrain : terrains) {
                    // Delete storage data if present
                    if (terrain.getStorageId() != null) {
                        try {
                            storageService.delete(terrain.getStorageId());
                            storageCount++;
                        } catch (Exception e) {
                            log.warn(
                                    "Failed to delete storage {} for terrain chunk {}: {}",
                                    terrain.getStorageId(),
                                    terrain.getChunkKey(),
                                    e.getMessage());
                        }
                    }
                }

                terrainRepository.deleteAll(terrains);
                terrainChangeService.deleteByLayerDataId(layerDataId);
                terrainCount += terrains.size();
            }

            // Delete the layer itself
            layerRepository.delete(layer);
            layerCount++;
        }

        log.info(
                "Deleted {} layers ({} models, {} terrain chunks, {} storage items) for world {}",
                layerCount,
                modelCount,
                terrainCount,
                storageCount,
                worldId);
        return layerCount;
    }

    /**
     * Distinct world IDs that have layers (owner-level; avoids callers querying
     * the WLayer collection directly).
     */
    @Transactional(readOnly = true)
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WLayer.class, String.class);
    }

    /**
     * Duplicate ALL layers of a source world into a target world, including their
     * associated layer-type data (WLayerModel for MODEL layers, WLayerTerrain plus
     * external storage for GROUND layers). Owner-level bulk operation so callers do
     * not touch the WLayer/WLayerModel/WLayerTerrain repositories directly
     * (data ownership).
     *
     * The layerDataId values are re-mapped to the newly created documents.
     *
     * @param sourceWorldId source world identifier (used as-is, no instance normalization)
     * @param targetWorldId target world identifier (must already exist)
     * @return number of duplicated layers
     */
    @Transactional
    public int duplicateToWorld(String sourceWorldId, String targetWorldId) {
        log.info("Duplicating layers from world {} to {}", sourceWorldId, targetWorldId);

        List<WLayer> sourceLayers = layerRepository.findByWorldIdOrderByOrderAsc(sourceWorldId);
        log.info("Found {} layers in source world {}", sourceLayers.size(), sourceWorldId);

        // Track old layerDataId -> new layerDataId mapping
        Map<String, String> layerDataIdMapping = new HashMap<>();

        int layerCount = 0;
        int modelCount = 0;
        int terrainCount = 0;
        int storageCount = 0;

        for (WLayer sourceLayer : sourceLayers) {
            String oldLayerDataId = sourceLayer.getLayerDataId();
            String newLayerDataId = null;

            // Duplicate layer-specific data based on type
            if (sourceLayer.getLayerType() == LayerType.MODEL) {
                // Duplicate WLayerModel entities
                List<WLayerModel> sourceModels = modelRepository.findByLayerDataIdOrderByOrder(oldLayerDataId);
                log.debug("Duplicating {} model entities for layer {}", sourceModels.size(), sourceLayer.getName());

                for (WLayerModel sourceModel : sourceModels) {
                    WLayerModel targetModel = WLayerModel.builder()
                            .worldId(targetWorldId)
                            .name(sourceModel.getName())
                            .title(sourceModel.getTitle())
                            .layerDataId(oldLayerDataId) // Keep same for now
                            .mountX(sourceModel.getMountX())
                            .mountY(sourceModel.getMountY())
                            .mountZ(sourceModel.getMountZ())
                            .rotation(sourceModel.getRotation())
                            .referenceModelId(sourceModel.getReferenceModelId())
                            .order(sourceModel.getOrder())
                            .content(sourceModel.getContent())
                            .groups(sourceModel.getGroups())
                            .terrainChunks(new ArrayList<>()) // terrain of MODEL layers is not duplicated
                            .build();

                    targetModel.touchCreate();
                    modelRepository.save(targetModel);

                    // Use the new MongoDB id as the new layerDataId
                    if (newLayerDataId == null) {
                        newLayerDataId = targetModel.getId();
                        layerDataIdMapping.put(oldLayerDataId, newLayerDataId);
                    }

                    modelCount++;
                }

            } else if (sourceLayer.getLayerType() == LayerType.GROUND) {
                // Duplicate WLayerTerrain entities
                List<WLayerTerrain> sourceTerrains =
                        terrainRepository.findByWorldIdAndLayerDataId(sourceWorldId, oldLayerDataId);
                log.debug("Duplicating {} terrain chunks for layer {}", sourceTerrains.size(), sourceLayer.getName());

                for (WLayerTerrain sourceTerrain : sourceTerrains) {
                    WLayerTerrain targetTerrain = WLayerTerrain.builder()
                            .worldId(targetWorldId)
                            .layerDataId(oldLayerDataId) // Keep same for now
                            .chunkKey(sourceTerrain.getChunkKey())
                            .compressed(sourceTerrain.isCompressed())
                            .build();

                    // Duplicate storage data if present
                    if (sourceTerrain.getStorageId() != null) {
                        String newStorageId = storageService.duplicate(sourceTerrain.getStorageId(), targetWorldId);
                        targetTerrain.setStorageId(newStorageId);
                        storageCount++;
                    }

                    targetTerrain.touchCreate();
                    terrainRepository.save(targetTerrain);

                    // Use the new MongoDB id as the new layerDataId
                    if (newLayerDataId == null) {
                        newLayerDataId = targetTerrain.getId();
                        layerDataIdMapping.put(oldLayerDataId, newLayerDataId);
                    }

                    terrainCount++;
                }
            }

            // Duplicate WLayer entity
            WLayer targetLayer = WLayer.builder()
                    .worldId(targetWorldId)
                    .name(sourceLayer.getName())
                    .title(sourceLayer.getTitle())
                    .layerType(sourceLayer.getLayerType())
                    .layerDataId(newLayerDataId != null ? newLayerDataId : oldLayerDataId)
                    .allChunks(sourceLayer.isAllChunks())
                    .affectedChunks(sourceLayer.getAffectedChunks())
                    .order(sourceLayer.getOrder())
                    .enabled(sourceLayer.isEnabled())
                    .groups(sourceLayer.getGroups())
                    .baseGround(sourceLayer.isBaseGround())
                    .build();

            targetLayer.touchCreate();
            layerRepository.save(targetLayer);
            layerCount++;
        }

        // Update layerDataId references in duplicated models/terrains
        updateDuplicatedLayerDataIdReferences(targetWorldId, layerDataIdMapping);

        log.info(
                "Duplicated {} layers ({} models, {} terrains, {} storage items) from world {} to {}",
                layerCount,
                modelCount,
                terrainCount,
                storageCount,
                sourceWorldId,
                targetWorldId);
        return layerCount;
    }

    /**
     * Update layerDataId references in duplicated WLayerModel and WLayerTerrain
     * entities to use the new layerDataId values.
     */
    private void updateDuplicatedLayerDataIdReferences(String targetWorldId, Map<String, String> layerDataIdMapping) {
        // Update WLayerModel layerDataId
        // Note: WLayerModelRepository doesn't have findByWorldId(), so we need to iterate through all layers
        List<WLayer> targetLayers = layerRepository.findByWorldIdOrderByOrderAsc(targetWorldId);
        for (WLayer layer : targetLayers) {
            if (layer.getLayerType() != LayerType.MODEL) continue;
            List<WLayerModel> targetModels = modelRepository.findByLayerDataIdOrderByOrder(layer.getLayerDataId());
            for (WLayerModel model : targetModels) {
                String newLayerDataId = layerDataIdMapping.get(model.getLayerDataId());
                if (newLayerDataId != null) {
                    model.setLayerDataId(newLayerDataId);
                    model.touchUpdate();
                    modelRepository.save(model);
                }
            }
        }

        // Update WLayerTerrain layerDataId
        List<WLayerTerrain> targetTerrains = terrainRepository.findByWorldId(targetWorldId);
        for (WLayerTerrain terrain : targetTerrains) {
            String newLayerDataId = layerDataIdMapping.get(terrain.getLayerDataId());
            if (newLayerDataId != null) {
                terrain.setLayerDataId(newLayerDataId);
                terrain.touchUpdate();
                terrainRepository.save(terrain);
            }
        }
    }

    // ==================== EPOCH MANAGEMENT (data ownership) ====================

    /**
     * Validate epoch consistency for this world's layer documents.
     */
    public EpochProcessResult validateEpochs(String worldId, List<WEpochMeta> epochMetas) {
        return EpochArrayHelper.validate(mongoTemplate, WLayer.class, "layer", worldId, epochMetas);
    }

    /**
     * Propagate a new epoch by copying it into documents that hold the source epoch.
     */
    public EpochProcessResult createEpoch(String worldId, int sourceEpoch, int newEpoch) {
        return EpochArrayHelper.create(mongoTemplate, WLayer.class, "layer", worldId, sourceEpoch, newEpoch);
    }

    /**
     * Remove an epoch from all of this world's layer documents.
     */
    public EpochProcessResult deleteEpoch(String worldId, int epoch) {
        return EpochArrayHelper.delete(mongoTemplate, WLayer.class, "layer", worldId, epoch);
    }

    // ==================== SYNC DOCUMENT FACADE ====================
    // Raw org.bson.Document access for the SYNC cluster (world-control). Keeps
    // data ownership with this service (layers, terrain chunks incl. their
    // storage, and models) while preserving the raw-document behavior sync
    // requires: _class fields stay untouched and schema migration is
    // applied externally on the raw JSON. worldId is matched exactly as stored.

    /**
     * Export all layer documents of a world filtered by layer type, as raw
     * MongoDB Documents.
     */
    @Transactional(readOnly = true)
    public List<Document> exportLayerDocuments(String worldId, LayerType type) {
        String collectionName = mongoTemplate.getCollectionName(WLayer.class);
        Query query =
                new Query(Criteria.where("worldId").is(worldId).and("layerType").is(type.name()));
        return mongoTemplate.find(query, Document.class, collectionName);
    }

    /**
     * Find a single layer document by worldId + title (the sync layer identity).
     */
    @Transactional(readOnly = true)
    public Optional<Document> findLayerDocumentByWorldIdAndName(String worldId, String title) {
        String collectionName = mongoTemplate.getCollectionName(WLayer.class);
        Query query =
                new Query(Criteria.where("worldId").is(worldId).and("title").is(title));
        return Optional.ofNullable(mongoTemplate.findOne(query, Document.class, collectionName));
    }

    /**
     * Upsert a raw layer document, reconciling the {@code _id} by the sync
     * unique key (worldId + title): reuse the existing document's {@code _id}
     * when present, otherwise let MongoDB assign a new one.
     */
    @Transactional
    public Document upsertLayerDocument(Document doc) {
        String collectionName = mongoTemplate.getCollectionName(WLayer.class);
        Query query = new Query(Criteria.where("worldId")
                .is(doc.getString("worldId"))
                .and("title")
                .is(doc.getString("title")));
        Document existing = mongoTemplate.findOne(query, Document.class, collectionName);
        doc.remove("_id");
        if (existing != null) {
            doc.put("_id", existing.get("_id"));
        }
        return mongoTemplate.save(doc, collectionName);
    }

    /**
     * Find all terrain chunk entities of a layer (by worldId + layerDataId).
     */
    @Transactional(readOnly = true)
    public List<WLayerTerrain> findTerrainsByWorldIdAndLayerDataId(String worldId, String layerDataId) {
        return terrainRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
    }

    /**
     * Load the raw terrain chunk JSON from storage, decompressing when the
     * chunk was stored compressed. Reproduces the sync export storage read
     * (storageService.load + optional GZIP decode). The caller must ensure the
     * terrain has a storageId.
     */
    @Transactional(readOnly = true)
    public String loadTerrainChunkRawJson(WLayerTerrain terrain) throws java.io.IOException {
        try (InputStream stream = storageService.load(terrain.getStorageId())) {
            byte[] data = stream.readAllBytes();
            if (terrain.isCompressed()) {
                try (java.io.ByteArrayInputStream bis = new java.io.ByteArrayInputStream(data);
                        GZIPInputStream gzis = new GZIPInputStream(bis)) {
                    return new String(gzis.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
            return new String(data, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /**
     * Schema information of a terrain chunk's first StorageData block.
     */
    public record TerrainChunkSchema(String schema, String schemaVersion) {}

    /**
     * Read the schema/schemaVersion from the first storage block of a layer's
     * first terrain chunk. Reproduces the sync schema export; the raw index-0
     * chunk read is delegated to the storage owner ({@link StorageService#readStoredSchema})
     * so this service does not query the storage_data collection directly.
     * Returns empty when there is no terrain, no storageId, or no storage block.
     */
    @Transactional(readOnly = true)
    public Optional<TerrainChunkSchema> readFirstTerrainChunkSchema(String worldId, String layerDataId) {
        List<WLayerTerrain> terrains = terrainRepository.findByWorldIdAndLayerDataId(worldId, layerDataId);
        if (terrains.isEmpty()) {
            return Optional.empty();
        }
        WLayerTerrain first = terrains.get(0);
        if (first.getStorageId() == null) {
            return Optional.empty();
        }
        StorageService.StoredSchema stored = storageService.readStoredSchema(first.getStorageId());
        if (stored == null) {
            return Optional.empty();
        }
        return Optional.of(new TerrainChunkSchema(stored.schema(), stored.schemaVersion()));
    }

    /**
     * Delete a single terrain chunk entity (document only, matching the
     * previous sync removeOvertaken behavior which did not touch storage).
     */
    @Transactional
    public void deleteTerrain(WLayerTerrain terrain) {
        terrainRepository.delete(terrain);
    }

    /**
     * Export all model documents of a layer (by layerDataId) as raw Documents.
     */
    @Transactional(readOnly = true)
    public List<Document> exportModelDocumentsByLayerDataId(String layerDataId) {
        String collectionName = mongoTemplate.getCollectionName(WLayerModel.class);
        Query query = new Query(Criteria.where("layerDataId").is(layerDataId));
        return mongoTemplate.find(query, Document.class, collectionName);
    }

    /**
     * Find a single model document by worldId + layerDataId + title (the sync
     * model identity).
     */
    @Transactional(readOnly = true)
    public Optional<Document> findModelDocumentByWorldIdAndLayerDataIdAndName(
            String worldId, String layerDataId, String name) {
        String collectionName = mongoTemplate.getCollectionName(WLayerModel.class);
        Query query = new Query(Criteria.where("worldId")
                .is(worldId)
                .and("layerDataId")
                .is(layerDataId)
                .and("title")
                .is(name));
        return Optional.ofNullable(mongoTemplate.findOne(query, Document.class, collectionName));
    }

    /**
     * Upsert a raw model document, reconciling the {@code _id} by the sync
     * unique key (worldId + layerDataId + title): reuse the existing document's
     * {@code _id} when present, otherwise let MongoDB assign a new one.
     */
    @Transactional
    public Document upsertModelDocument(Document doc) {
        String collectionName = mongoTemplate.getCollectionName(WLayerModel.class);
        Query query = new Query(Criteria.where("worldId")
                .is(doc.getString("worldId"))
                .and("layerDataId")
                .is(doc.getString("layerDataId"))
                .and("title")
                .is(doc.getString("title")));
        Document existing = mongoTemplate.findOne(query, Document.class, collectionName);
        // The terrain belongs to this database, not to the source of the document.
        doc.remove("terrainChunks");
        if (existing == null) {
            doc.put("terrainChunks", new ArrayList<>());
        } else if (existing.get("terrainChunks") != null) {
            doc.put("terrainChunks", existing.get("terrainChunks"));
        }
        doc.remove("_id");
        if (existing != null) {
            doc.put("_id", existing.get("_id"));
        }
        return mongoTemplate.save(doc, collectionName);
    }

    /**
     * Delete a single model entity (matching the previous sync removeOvertaken
     * behavior which deleted the model document directly).
     */
    @Transactional
    public void deleteModel(WLayerModel model) {
        modelRepository.delete(model);
    }
}
