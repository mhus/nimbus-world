package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.network.messages.ChunkDataTransferObject;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.shared.types.SchemaVersion;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.util.FastNoiseLite;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import jakarta.annotation.PostConstruct;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Service für Verwaltung von Welt-Chunks (inline oder extern gespeicherter Datenblock).
 * Chunks exist separately for each world/zone.
 * Instances CANNOT have their own chunks - always taken from the defined world.
 * List loading does NOT fall back to main world.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WChunkService implements StorageProvider {

    public static final String STORAGE_SCHEMA = "WChunkStorage";
    public static final SchemaVersion STORAGE_SCHEMA_VERSION = SchemaVersion.create("1.0.1");

    private final WChunkRepository repository;
    private final WChunkInfoRepository chunkInfoRepository;
    private final StorageService storageService;
    private final WWorldService worldService;
    private final WItemPositionService itemRegistryService;
    private final MongoTemplate mongoTemplate;

    @Value("${nimbus.chunk.compression.enabled:true}")
    private boolean compressionEnabled;

    private final ObjectMapper objectMapper = new ObjectMapper();

    // Noise generator for terrain generation (amplitude fixed at 5)
    private FastNoiseLite noise;
    private static final int TERRAIN_AMPLITUDE = 5;

    @PostConstruct
    private void initNoise() {
        noise = new FastNoiseLite(1337);
        noise.SetFrequency(0.02f); // Controls terrain smoothness
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Find chunk by chunkKey.
     * Instances always look up in their world (without instance suffix).
     */
    @Transactional(readOnly = true)
    public Optional<WChunk> find(WorldId worldId, String chunkKey) {
        var lookupWorld = worldId.toBaseWorldId();
        return findNewest(lookupWorld.getId(), chunkKey);
    }

    /**
     * Epoch-unfiltered single-chunk lookup. Because the same worldId+chunk may
     * have multiple documents (one per epoch grouping), the derived Optional
     * query would throw {@code IncorrectResultSizeDataAccessException}; instead we
     * load all variants and return the most recently updated one.
     */
    private Optional<WChunk> findNewest(String worldId, String chunkKey) {
        return repository.findAllByWorldIdAndChunk(worldId, chunkKey).stream()
                .max(Comparator.comparing(c -> c.getUpdatedAt() != null ? c.getUpdatedAt() : Instant.EPOCH));
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Find all chunk versions by chunkKey (multiple chunks possible due to epoch variants).
     */
    @Transactional(readOnly = true)
    public List<WChunk> findAll(WorldId worldId, String chunkKey) {
        var lookupWorld = worldId.toBaseWorldId();
        return repository.findAllByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
    }

    // ==================== EPOCH-AWARE QUERIES ====================

    /**
     * Find chunk by chunkKey filtered by epoch.
     */
    @Transactional(readOnly = true)
    public Optional<WChunk> find(WorldId worldId, String chunkKey, int epoch) {
        var lookupWorld = worldId.toBaseWorldId();
        return repository.findFirstByWorldIdAndChunkAndEpochesContainingOrderByUpdatedAtDesc(
                lookupWorld.getId(), chunkKey, epoch);
    }

    /**
     * Load chunk data filtered by epoch.
     * Falls back to non-epoch find if no epoch-specific chunk exists.
     */
    @Transactional(readOnly = true)
    public Optional<ChunkData> loadChunkData(WorldId worldId, String chunkKey, boolean create, int epoch) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();

        // Try epoch-specific chunk first
        Optional<WChunk> chunkOpt = repository.findFirstByWorldIdAndChunkAndEpochesContainingOrderByUpdatedAtDesc(
                lookupWorld.getId(), chunkKey, epoch);

        if (chunkOpt.isPresent()) {
            WChunk entity = chunkOpt.get();
            if (entity.getStorageId() == null) {
                log.warn(
                        "Chunk ohne StorageId gefunden chunkKey={} world={} epoch={}",
                        chunkKey,
                        worldId.getId(),
                        epoch);
                return Optional.empty();
            }

            try (InputStream inputStream = storageService.load(entity.getStorageId())) {
                if (inputStream == null) {
                    return Optional.empty();
                }
                if (entity.isCompressed()) {
                    try (InputStream stream = new GZIPInputStream(inputStream)) {
                        return Optional.ofNullable(objectMapper.readValue(stream, ChunkData.class));
                    }
                }
                return Optional.ofNullable(objectMapper.readValue(inputStream, ChunkData.class));
            } catch (Exception e) {
                log.warn(
                        "ChunkData Deserialisierung fehlgeschlagen chunkKey={} world={} epoch={}",
                        chunkKey,
                        worldId.getId(),
                        epoch,
                        e);
                return Optional.empty();
            }
        } else if (create) {
            log.debug(
                    "Chunk not found in DB for epoch, generating default: chunkKey={} world={} epoch={}",
                    chunkKey,
                    lookupWorld.getId(),
                    epoch);
            var data = generateDefaultChunk(lookupWorld.getId(), chunkKey);
            return Optional.ofNullable(data);
        } else {
            return Optional.empty();
        }
    }

    /**
     * Get chunk stream filtered by epoch.
     */
    @Transactional(readOnly = true)
    public InputStream getStream(WorldId worldId, String chunkKey, int epoch) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();

        WChunk chunk = repository
                .findFirstByWorldIdAndChunkAndEpochesContainingOrderByUpdatedAtDesc(
                        lookupWorld.getId(), chunkKey, epoch)
                .orElse(null);

        if (chunk == null || chunk.getStorageId() == null) {
            return new ByteArrayInputStream(new byte[0]);
        }

        InputStream stream = storageService.load(chunk.getStorageId());
        if (stream == null) {
            return new ByteArrayInputStream(new byte[0]);
        }

        if (chunk.isCompressed()) {
            try {
                return new GZIPInputStream(stream);
            } catch (Exception e) {
                log.error(
                        "Fehler beim Dekomprimieren von Chunk chunkKey={} world={} epoch={}",
                        chunkKey,
                        worldId.getId(),
                        epoch,
                        e);
                return new ByteArrayInputStream(new byte[0]);
            }
        }

        return stream;
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Get chunk stream.
     * Filters out instances.
     */
    @Transactional(readOnly = true)
    public InputStream getStream(WorldId worldId, String chunkKey) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();

        WChunk chunk = findNewest(lookupWorld.getId(), chunkKey).orElse(null);

        if (chunk == null || chunk.getStorageId() == null) {
            return new ByteArrayInputStream(new byte[0]);
        }

        // Alle Chunks sind jetzt extern gespeichert - Stream direkt vom StorageService zurückgeben
        InputStream stream = storageService.load(chunk.getStorageId());
        if (stream == null) {
            return new ByteArrayInputStream(new byte[0]);
        }

        // Dekomprimierung wenn nötig
        if (chunk.isCompressed()) {
            try {
                return new GZIPInputStream(stream);
            } catch (Exception e) {
                log.error("Fehler beim Dekomprimieren von Chunk chunkKey={} world={}", chunkKey, worldId.getId(), e);
                return new ByteArrayInputStream(new byte[0]);
            }
        }

        return stream;
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Get compressed stream without decompression.
     * Returns raw compressed data for client-side decompression (future use).
     * Filters out instances.
     */
    @Transactional(readOnly = true)
    public InputStream getCompressedStream(WorldId worldId, String chunkKey) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();

        WChunk chunk = findNewest(lookupWorld.getId(), chunkKey).orElse(null);

        if (chunk == null || chunk.getStorageId() == null) {
            return new ByteArrayInputStream(new byte[0]);
        }

        // Return raw stream (no decompression)
        InputStream stream = storageService.load(chunk.getStorageId());
        return stream != null ? stream : new ByteArrayInputStream(new byte[0]);
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Load chunk data.
     * Filters out instances.
     */
    @Transactional(readOnly = true)
    public Optional<ChunkData> loadChunkData(WorldId worldId, String chunkKey, boolean create) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();

        Optional<WChunk> chunkOpt = findNewest(lookupWorld.getId(), chunkKey);

        if (chunkOpt.isPresent()) {
            // Chunk exists in database - load it
            WChunk entity = chunkOpt.get();
            if (entity.getStorageId() == null) {
                log.warn("Chunk ohne StorageId gefunden chunkKey={} world={}", chunkKey, worldId.getId());
                return Optional.empty();
            }

            // Alle Chunks sind jetzt extern gespeichert - Stream-basierte Deserialisierung
            try (InputStream inputStream = storageService.load(entity.getStorageId())) {
                if (inputStream == null) {
                    return Optional.empty();
                }
                // Direkte Deserialisierung vom Stream ohne Memory-Verschwendung
                if (entity.isCompressed()) {
                    try (InputStream stream = new GZIPInputStream(inputStream)) {
                        return Optional.ofNullable(objectMapper.readValue(stream, ChunkData.class));
                    }
                }
                ChunkData chunkData = objectMapper.readValue(inputStream, ChunkData.class);
                return Optional.ofNullable(chunkData);

            } catch (Exception e) {
                log.warn(
                        "ChunkData Deserialisierung fehlgeschlagen chunkKey={} world={}", chunkKey, worldId.getId(), e);
                return Optional.empty();
            }
        } else if (create) {
            // Chunk not found - generate default chunk based on world settings
            log.debug("Chunk not found in DB, generating default: chunkKey={} world={}", chunkKey, lookupWorld.getId());
            var data = generateDefaultChunk(lookupWorld.getId(), chunkKey);
            return Optional.ofNullable(data);
        } else {
            // Chunk not found and create=false - return empty
            return Optional.empty();
        }
    }

    /**
     * Calculate noise-based height for terrain generation.
     * This method is public so it can be used externally (e.g., from OceanBuilder).
     *
     * @param worldX World X coordinate
     * @param worldZ World Z coordinate
     * @param groundLevel Base ground level
     * @return Height value (groundLevel + noise offset with amplitude)
     */
    public int getNoiseHeight(int worldX, int worldZ, int groundLevel) {
        float noiseValue = noise.GetNoise(worldX, worldZ);
        // noiseValue is between -1.0 and 1.0
        // Scale by amplitude and add to groundLevel
        int heightOffset = Math.round(noiseValue * TERRAIN_AMPLITUDE);
        return groundLevel + heightOffset;
    }

    /**
     * Generate default chunk based on world configuration.
     * Creates ground blocks with noise-based height variation and water blocks up to waterLevel.
     */
    private ChunkData generateDefaultChunk(String worldId, String chunkKey) {
        try {
            // Parse chunk coordinates from key (format: "cx:cz")
            String[] parts = chunkKey.split(":");
            if (parts.length != 2) {
                log.warn("Invalid chunk key format: {}", chunkKey);
                return null;
            }

            int cx = Integer.parseInt(parts[0]);
            int cz = Integer.parseInt(parts[1]);

            // Load world configuration
            WorldId lookupWorldId = WorldId.of(worldId).orElseThrow().toBaseWorldId();
            WWorld world = worldService.getByWorldId(lookupWorldId).orElse(null);
            if (world == null) {
                log.warn("World not found for default chunk generation: {}", worldId);
                return null;
            }

            int groundLevel = world.getGroundLevel();
            Integer waterLevel = world.getSeaLevel();
            String groundBlockType = world.getGroundBlockType();
            String waterBlockType = world.getSeaBlockType();

            var chunkSize = world.getPublicData().getChunkSize();

            // Calculate total block count for pre-allocation (estimated)
            int totalPositions = chunkSize * chunkSize;
            int waterBlocksPerPosition =
                    (waterLevel != null && waterLevel > groundLevel) ? (waterLevel - groundLevel) : 0;
            int estimatedBlockCount = totalPositions + (waterBlocksPerPosition * totalPositions);

            // Create chunk data
            ChunkData chunkData = new ChunkData();
            chunkData.setCx(cx);
            chunkData.setCz(cz);
            chunkData.setSize((byte) chunkSize);

            // Pre-allocate collections with estimated capacity
            List<Block> blocks = new ArrayList<>(estimatedBlockCount);
            Map<String, int[]> heightData = new HashMap<>(totalPositions);

            // Generate blocks for the chunk (32x32 xz area)
            for (int localX = 0; localX < chunkSize; localX++) {
                for (int localZ = 0; localZ < chunkSize; localZ++) {
                    int worldX = cx * chunkSize + localX;
                    int worldZ = cz * chunkSize + localZ;

                    // Calculate noise-based height for this position
                    int noiseHeight = getNoiseHeight(worldX, worldZ, groundLevel);

                    // Create ground block at noise-based height
                    if (noiseHeight >= 0 && groundBlockType != null) {
                        Block groundBlock = createBlockFast(worldX, noiseHeight, worldZ, groundBlockType);
                        // groundBlock.setFaceVisibility(1); // should be without bottom
                        blocks.add(groundBlock);
                    }

                    // Use StringBuilder for height key to avoid string concatenation overhead
                    String heightKey = new StringBuilder(12)
                            .append(worldX)
                            .append(',')
                            .append(worldZ)
                            .toString();

                    // Height data: [groundLevel, waterLevel (-1=none)]
                    int[] columnHeightData = new int[] {noiseHeight, waterLevel != null ? waterLevel : -1};
                    heightData.put(heightKey, columnHeightData);

                    // Create water blocks at waterLevel - only one flat layer
                    if (waterLevel != null && waterLevel > noiseHeight && waterBlockType != null) {
                        Block waterBlock = createBlockFast(worldX, waterLevel, worldZ, waterBlockType);
                        blocks.add(waterBlock);
                    }
                }
            }

            chunkData.setBlocks(blocks);
            chunkData.setHeightData(heightData);
            chunkData.setDeny(true);

            log.debug(
                    "Generated default chunk with noise: cx={}, cz={}, blocks={}, baseGroundLevel={}, amplitude={}, waterLevel={}",
                    cx,
                    cz,
                    blocks.size(),
                    groundLevel,
                    TERRAIN_AMPLITUDE,
                    waterLevel);

            return chunkData;

        } catch (Exception e) {
            log.error("Failed to generate default chunk: chunkKey={}", chunkKey, e);
            return null;
        }
    }

    /**
     * Optimized version of createBlock with reduced object allocations.
     */
    private Block createBlockFast(int x, int y, int z, String blockTypeId) {
        Block block = new Block();

        // Create position inline to reduce overhead
        Vector3Int position = new Vector3Int();
        position.setX(x);
        position.setY(y);
        position.setZ(z);
        block.setPosition(position);

        block.setBlockTypeId(blockTypeId);

        return block;
    }

    /**
     * Delete chunk. Removes ALL epoch variants of the chunk (an unfiltered delete
     * cannot target a single epoch, and the same worldId+chunk may have several
     * documents). Filters out instances.
     */
    @Transactional
    public boolean delete(WorldId worldId, String chunkKey) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();
        List<WChunk> variants = repository.findAllByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
        if (variants.isEmpty()) {
            return false;
        }
        for (WChunk c : variants) {
            if (c.getStorageId() != null) {
                safeDeleteExternal(storageService, c.getStorageId());
            }
            repository.delete(c);
        }
        chunkInfoRepository.deleteByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
        log.debug(
                "Chunk gelöscht (alle {} Epoch-Varianten) chunkKey={} world={}",
                variants.size(),
                chunkKey,
                lookupWorld.getId());
        return true;
    }

    /**
     * Delete a chunk only for the given epoch, preserving it in the other epochs its
     * document belongs to. Reads are flat (no cross-epoch inheritance), so pulling the
     * epoch makes find(...,epoch) resolve to empty = "deleted for that epoch" while the
     * remaining epochs are untouched.
     *
     * <p>The document is read once (cheap — the heavy payload lives in external storage
     * behind storageId), then mutated directly in the database rather than via an entity
     * save: a single {@code $pull} when other epochs remain, or a direct document remove
     * when this was the last epoch (then the external storage and the mirroring WChunkInfo
     * are cleaned up too). The remove is guarded by {@code epoches == [epoch]} so a
     * concurrent epoch add ({@code $addToSet}) between the read and the delete cannot be
     * clobbered — if the guard misses, it falls back to a plain pull and keeps the storage.
     *
     * @return true if a matching document was found and updated/removed
     */
    @Transactional
    public boolean delete(WorldId worldId, String chunkKey, int epoch) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        String wid = worldId.toBaseWorldId().getId();

        WChunk chunk = repository
                .findFirstByWorldIdAndChunkAndEpochesContainingOrderByUpdatedAtDesc(wid, chunkKey, epoch)
                .orElse(null);
        if (chunk == null) {
            return false; // already absent for this epoch
        }

        boolean lastEpoch = chunk.getEpoches() != null
                && chunk.getEpoches().size() == 1
                && chunk.getEpoches().contains(epoch);

        if (lastEpoch) {
            // Remove the whole document, but only if it still holds exactly [epoch]
            // (guards against a concurrent $addToSet after our read).
            Query guarded = new Query(
                    Criteria.where("id").is(chunk.getId()).and("epoches").is(List.of(epoch)));
            long removed = mongoTemplate.remove(guarded, WChunk.class).getDeletedCount();
            if (removed == 1) {
                if (chunk.getStorageId() != null) {
                    safeDeleteExternal(storageService, chunk.getStorageId());
                }
                pullChunkInfoEpoch(wid, chunkKey, epoch);
                log.debug(
                        "Chunk in Epoche {} gelöscht (letzte Epoche → Dokument + Storage entfernt) chunkKey={} world={}",
                        epoch,
                        chunkKey,
                        wid);
                return true;
            }
            // Concurrent add repopulated epoches → fall through to a plain pull.
        }

        // Other epochs remain: atomically pull just this epoch; storage stays (shared).
        mongoTemplate.updateFirst(
                new Query(Criteria.where("id").is(chunk.getId())), new Update().pull("epoches", epoch), WChunk.class);
        pullChunkInfoEpoch(wid, chunkKey, epoch);
        log.debug("Chunk-Epoche {} entfernt (weitere Epochen bleiben) chunkKey={} world={}", epoch, chunkKey, wid);
        return true;
    }

    /**
     * Mirror an epoch-scoped delete on the WChunkInfo document: pull the epoch, or remove
     * the info document when this was its last epoch (guarded against concurrent adds).
     */
    private void pullChunkInfoEpoch(String worldId, String chunkKey, int epoch) {
        WChunkInfo info = chunkInfoRepository
                .findByWorldIdAndChunkAndEpochesContaining(worldId, chunkKey, epoch)
                .orElse(null);
        if (info == null) {
            return;
        }
        boolean lastEpoch = info.getEpoches() != null
                && info.getEpoches().size() == 1
                && info.getEpoches().contains(epoch);
        if (lastEpoch) {
            Query guarded = new Query(
                    Criteria.where("id").is(info.getId()).and("epoches").is(List.of(epoch)));
            if (mongoTemplate.remove(guarded, WChunkInfo.class).getDeletedCount() == 1) {
                return;
            }
        }
        mongoTemplate.updateFirst(
                new Query(Criteria.where("id").is(info.getId())),
                new Update().pull("epoches", epoch),
                WChunkInfo.class);
    }

    /**
     * A rendered version of a chunk.
     *
     * @param epoches epochs the data is valid for
     */
    public record ChunkVersion(ChunkData data, List<Integer> epoches) {}

    /**
     * Replace all epoch variants of a chunk. The new ones are saved before the old ones are deleted, a reader
     * finds one of them at any time. If saving fails the old ones stay.
     *
     * @param versions new versions, the chunk is deleted if there are none
     */
    @Transactional
    public void replaceChunkVersions(WorldId worldId, String chunkKey, List<ChunkVersion> versions) {
        if (versions.isEmpty()) {
            deleteAllChunkVersions(worldId, chunkKey);
            return;
        }
        List<WChunk> oldVersions = findAll(worldId, chunkKey);
        for (ChunkVersion version : versions) {
            saveChunkWithEpoches(worldId, chunkKey, version.data(), version.epoches());
        }
        for (WChunk old : oldVersions) {
            repository.delete(old);
            if (old.getStorageId() != null) {
                safeDeleteExternal(storageService, old.getStorageId());
            }
        }
        log.debug(
                "Replaced {} chunk versions by {}: chunkKey={} world={}",
                oldVersions.size(),
                versions.size(),
                chunkKey,
                worldId.getId());
    }

    /**
     * Delete all epoch variants of a chunk.
     * To render a chunk again use {@link #replaceChunkVersions}, readers would miss it in the meantime.
     */
    @Transactional
    public void deleteAllChunkVersions(WorldId worldId, String chunkKey) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        var lookupWorld = worldId.toBaseWorldId();
        List<WChunk> allVersions = repository.findAllByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
        for (WChunk c : allVersions) {
            if (c.getStorageId() != null) {
                safeDeleteExternal(storageService, c.getStorageId());
            }
        }
        repository.deleteAllByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
        chunkInfoRepository.deleteAllByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
        log.debug("Deleted {} chunk versions: chunkKey={} world={}", allVersions.size(), chunkKey, lookupWorld.getId());
    }

    /**
     * Save chunk data with explicit epoches assignment.
     * Creates a NEW WChunk document (does not update existing ones).
     * Used by the epoch-aware renderer that creates multiple chunks per chunkKey.
     */
    @Transactional
    public WChunk saveChunkWithEpoches(WorldId worldId, String chunkKey, ChunkData data, List<Integer> epoches) {
        if (Strings.isBlank(worldId.getId()) || Strings.isBlank(chunkKey)) {
            throw new IllegalArgumentException("worldId und chunkKey erforderlich");
        }
        if (data == null) throw new IllegalArgumentException("ChunkData erforderlich");
        if (worldId.isCollection() || (worldId.isInstance() && !worldId.isEditorInstance())) {
            throw new IllegalArgumentException("Chunks können nur für Welten/Zonen gespeichert werden");
        }

        // Extract server metadata from blocks
        Map<String, Map<String, String>> infoServer = extractServerMetadata(data);

        data.setStatus(null);
        data.setI(null);

        String json;
        try {
            json = objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("Serialisierung ChunkData fehlgeschlagen", e);
        }

        // Create new WChunk entity
        WWorld world = worldService.getByWorldId(worldId).orElseThrow();
        WChunk entity = WChunk.builder()
                .worldId(worldId.getId())
                .chunk(chunkKey)
                .chunkSize(world.getPublicData().getChunkSize())
                .epoches(epoches)
                .build();
        entity.touchCreate();

        // Set hex coordinate
        var chunkCoordinates = TypeUtil.parseChunkCoord(chunkKey);
        var mainHex = HexMathUtil.getDominantHexForChunk(world, chunkCoordinates[0], chunkCoordinates[1]);
        entity.setHex(TypeUtil.toStringHexCoord(mainHex));

        // Compress
        byte[] dataBytes;
        if (compressionEnabled) {
            try (ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
                gzip.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                gzip.finish();
                dataBytes = buffer.toByteArray();
                entity.setCompressed(true);
            } catch (Exception e) {
                throw new IllegalStateException("Komprimierung ChunkData fehlgeschlagen", e);
            }
        } else {
            dataBytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            entity.setCompressed(false);
        }

        // Store externally
        try (InputStream stream = new ByteArrayInputStream(dataBytes)) {
            StorageService.StorageInfo storageInfo = storageService.store(
                    STORAGE_SCHEMA, STORAGE_SCHEMA_VERSION, worldId.getId(), "chunk/" + chunkKey, stream);
            entity.setStorageId(storageInfo.id());
        } catch (Exception e) {
            throw new IllegalStateException("Speichern ChunkData fehlgeschlagen", e);
        }

        entity.setInfoServer(infoServer.isEmpty() ? null : infoServer);
        entity.setBlockCount(data.getBlocks().size());
        entity.touchUpdate();
        return repository.save(entity);
    }

    private void safeDeleteExternal(StorageService storage, String storageId) {
        try {
            storage.delete(storageId);
        } catch (Exception e) {
            log.warn("Externer Chunk-Speicher konnte nicht gelöscht werden id={}", storageId, e);
        }
    }

    /**
     * Convert ChunkData to ChunkDataTransferObject for network transmission.
     * Used for generated chunks that are not yet saved to database.
     *
     * @param worldId World identifier
     * @param chunkData Generated chunk data
     * @return Transfer object for network transmission
     */
    public ChunkDataTransferObject chunkDataToTransferObject(WorldId worldId, ChunkData chunkData) {
        if (chunkData == null) return null;
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }

        // Load items for this chunk from registry
        var items = itemRegistryService.getItemsInChunk(worldId, chunkData.getCx(), chunkData.getCz());
        if (!items.isEmpty()) {
            log.info(
                    "Loaded {} items for chunk transfer object: worldId={} cx={} cz={}",
                    items.size(),
                    worldId.getId(),
                    chunkData.getCx(),
                    chunkData.getCz());
        }

        return ChunkDataTransferObject.builder()
                .cx(chunkData.getCx())
                .cz(chunkData.getCz())
                .b(chunkData.getBlocks())
                .i(items.isEmpty() ? null : items)
                .h(chunkData.getHeightData())
                .deny(chunkData.getDeny())
                .backdrop(convertBackdrop(chunkData.getBackdrop()))
                .a(chunkData.getA())
                .build();
    }

    /**
     * Convert WChunk to ChunkDataTransferObject for network transmission.
     * If chunk is compressed in storage, directly uses compressed storage data.
     * If not compressed, loads and converts ChunkData normally.
     *
     * @param worldId World identifier
     * @param chunk WChunk entity
     * @return Transfer object optimized for network transmission
     */
    public ChunkDataTransferObject toTransferObject(WorldId worldId, WChunk chunk) {
        if (chunk == null) return null;
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }

        String chunkKey = chunk.getChunk();
        int cx = Integer.parseInt(chunkKey.split(":")[0]);
        int cz = Integer.parseInt(chunkKey.split(":")[1]);

        // Load items for this chunk from registry
        var items = itemRegistryService.getItemsInChunk(worldId, cx, cz);
        if (!items.isEmpty()) {
            log.info(
                    "Loaded {} items for chunk transfer object: worldId={} cx={} cz={}",
                    items.size(),
                    worldId.getId(),
                    cx,
                    cz);
        }

        // If chunk is compressed in storage, use storage data directly
        if (chunk.isCompressed() && chunk.getStorageId() != null) {
            try (InputStream compressedStream = storageService.load(chunk.getStorageId())) {
                if (compressedStream == null) {
                    log.warn("Compressed chunk has no storage data: chunkKey={}", chunkKey);
                    return null;
                }

                // Read all bytes from stream (already compressed ChunkData)
                byte[] compressedData = compressedStream.readAllBytes();

                log.debug(
                        "Using compressed storage data directly: chunkKey={} size={} bytes",
                        chunkKey,
                        compressedData.length);

                // Return with compressed ChunkData as-is
                return ChunkDataTransferObject.builder()
                        .cx(cx)
                        .cz(cz)
                        .i(items.isEmpty() ? null : items) // items not compressed
                        .c(compressedData) // compressed ChunkData from storage (as-is)
                        .build();

            } catch (Exception e) {
                log.error("Failed to load compressed storage data: chunkKey={}", chunkKey, e);
                // Fall through to normal loading
            }
        }

        // Uncompressed: Load ChunkData and convert normally
        Optional<ChunkData> chunkDataOpt = loadChunkData(worldId, chunkKey, false);
        if (chunkDataOpt.isEmpty()) {
            log.warn("Chunk data not found: chunkKey={}", chunkKey);
            return null;
        }

        ChunkData chunkData = chunkDataOpt.get();

        return ChunkDataTransferObject.builder()
                .cx(chunkData.getCx())
                .cz(chunkData.getCz())
                .b(chunkData.getBlocks()) // blocks → b
                .i(items.isEmpty() ? null : items) // items from registry → i
                .h(chunkData.getHeightData())
                .deny(chunkData.getDeny())
                .backdrop(convertBackdrop(chunkData.getBackdrop()))
                .a(chunkData.getA())
                .build();
    }

    /**
     * Convert ChunkDataBackdropDTO to ChunkDataTransferObjectBackdropDTO.
     * Just directly assigns the lists since both DTOs are structurally identical.
     * TODO: These DTOs are structurally identical - consider unifying them in the generator
     */
    public de.mhus.nimbus.generated.network.messages.ChunkDataTransferObjectBackdropDTO convertBackdrop(
            de.mhus.nimbus.generated.types.ChunkDataBackdropDTO source) {
        if (source == null) return null;

        var target = new de.mhus.nimbus.generated.network.messages.ChunkDataTransferObjectBackdropDTO();
        target.setN(source.getN());
        target.setE(source.getE());
        target.setS(source.getS());
        target.setW(source.getW());
        return target;
    }

    /**
     * Get height data for a specific column (x, z) in chunk data.
     * Uses the heightData map with key format "worldX,worldZ" (world coordinates) to retrieve column data.
     *
     * @param chunkData Chunk data containing heightData
     * @param localX Local x coordinate within chunk (0 to chunkSize-1)
     * @param localZ Local z coordinate within chunk (0 to chunkSize-1)
     * @return HeightDataDto if found, null otherwise
     */
    public de.mhus.nimbus.world.shared.dto.HeightDataDto getHeightDataForColumn(
            ChunkData chunkData, int localX, int localZ) {
        if (chunkData == null || chunkData.getHeightData() == null) {
            return null;
        }

        // Convert local coordinates to world coordinates for map lookup
        int chunkSize = chunkData.getSize();
        int worldX = chunkData.getCx() * chunkSize + localX;
        int worldZ = chunkData.getCz() * chunkSize + localZ;

        String key = worldX + "," + worldZ;
        int[] columnData = chunkData.getHeightData().get(key);

        if (columnData == null || columnData.length < 2) {
            return null;
        }

        // Format: [groundLevel, waterLevel (-1=none), maxHeight?]
        int groundLevel = columnData[0];
        int waterLevel = columnData[1];
        Integer maxHeight = columnData.length > 2 ? columnData[2] : null;

        return new de.mhus.nimbus.world.shared.dto.HeightDataDto(groundLevel, waterLevel, maxHeight);
    }

    /**
     * Extract server metadata from blocks and remove it from block metadata.
     * Server metadata is stored separately in WChunk.infoServer to prevent sending it to clients.
     *
     * @param chunkData Chunk data containing blocks
     * @return Map of block coordinates to server metadata
     */
    private Map<String, Map<String, String>> extractServerMetadata(ChunkData chunkData) {
        Map<String, Map<String, String>> infoServer = new HashMap<>();

        if (chunkData.getBlocks() == null) {
            return infoServer;
        }

        for (Block block : chunkData.getBlocks()) {
            if (block.getMetadata() == null || block.getMetadata().getServer() == null) {
                continue;
            }

            // Extract position
            Vector3Int position = block.getPosition();
            if (position == null) {
                continue;
            }

            String coordinate = position.getX() + "," + position.getY() + "," + position.getZ();

            // Store server metadata
            Map<String, String> serverData = block.getMetadata().getServer();
            if (serverData != null && !serverData.isEmpty()) {
                infoServer.put(coordinate, new HashMap<>(serverData));
            }

            // Remove server metadata from block
            block.getMetadata().setServer(null);

            // Check if metadata is now empty (all fields null)
            if (isMetadataEmpty(block.getMetadata())) {
                block.setMetadata(null);
            }
        }

        return infoServer;
    }

    /**
     * Check if all fields in BlockMetadata are null.
     *
     * @param metadata BlockMetadata to check
     * @return true if all fields are null
     */
    private boolean isMetadataEmpty(de.mhus.nimbus.generated.types.BlockMetadata metadata) {
        if (metadata == null) {
            return true;
        }

        return metadata.getId() == null
                && metadata.getTitle() == null
                && metadata.getGroupId() == null
                && metadata.getServer() == null
                && metadata.getClient() == null
                && metadata.getInteractive() == null;
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Get server metadata for a specific block position.
     * Loads world, calculates chunk coordinates, loads chunk, and returns server info.
     *
     * @param worldId World identifier
     * @param x Block x coordinate (world coordinates)
     * @param y Block y coordinate (world coordinates)
     * @param z Block z coordinate (world coordinates)
     * @return Server metadata map for the block, empty if not found
     */
    public Optional<Map<String, String>> getServerInfo(WorldId worldId, int x, int y, int z) {
        // Load world to get chunkSize
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        WorldId lookupWorldId = worldId.toBaseWorldId();
        Optional<WWorld> worldOpt = worldService.getByWorldId(lookupWorldId.getId());
        if (worldOpt.isEmpty()) {
            log.warn("World not found for server info lookup: worldId={}", worldId);
            return Optional.empty();
        }

        WWorld world = worldOpt.get();
        String chunkKey = world.getChunkKey(x, z);

        log.trace("Looking up server info for block: worldId={}, pos=({},{},{}), chunk={}", worldId, x, y, z, chunkKey);

        // Load chunk
        Optional<WChunk> chunkOpt = find(lookupWorldId, chunkKey);
        if (chunkOpt.isEmpty()) {
            log.trace("Chunk not found for server info lookup: worldId={}, chunkKey={}", worldId, chunkKey);
            return Optional.empty();
        }

        // Get server info for block
        WChunk chunk = chunkOpt.get();
        return chunk.getServerInfoForBlock(x, y, z);
    }

    /**
     * Get server info for a block at world coordinates, filtered by epoch.
     */
    public Optional<Map<String, String>> getServerInfo(WorldId worldId, int x, int y, int z, int epoch) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("Chunks can't be in Collections");
        }
        WorldId lookupWorldId = worldId.toBaseWorldId();
        Optional<WWorld> worldOpt = worldService.getByWorldId(lookupWorldId.getId());
        if (worldOpt.isEmpty()) {
            log.warn("World not found for server info lookup: worldId={}", worldId);
            return Optional.empty();
        }

        WWorld world = worldOpt.get();
        String chunkKey = world.getChunkKey(x, z);

        Optional<WChunk> chunkOpt = find(lookupWorldId, chunkKey, epoch);
        if (chunkOpt.isEmpty()) {
            return Optional.empty();
        }

        return chunkOpt.get().getServerInfoForBlock(x, y, z);
    }

    // EPOCH-UNFILTERED: returns data across all epochs. Use the epoch-filtered overload for player/gameplay context.
    /**
     * Get all server info coordinate keys for a chunk.
     *
     * @param worldId World identifier
     * @param chunkKey Chunk key (e.g. "-1:1")
     * @return Set of coordinate keys (e.g. "-24,70,39"), or empty set if none
     */
    public Set<String> getServerInfoKeys(WorldId worldId, String chunkKey) {
        WorldId lookupWorldId = worldId.toBaseWorldId();
        Optional<WChunk> chunkOpt = find(lookupWorldId, chunkKey);
        if (chunkOpt.isEmpty()) {
            return Set.of();
        }
        WChunk chunk = chunkOpt.get();
        if (chunk.getInfoServer() == null) {
            return Set.of();
        }
        return chunk.getInfoServer().keySet();
    }

    /**
     * Set server info for a specific block position.
     * Creates or updates the entry in the chunk's infoServer map.
     *
     * @param worldId World identifier
     * @param x Block x coordinate (world coordinates)
     * @param y Block y coordinate (world coordinates)
     * @param z Block z coordinate (world coordinates)
     * @param serverInfo Server metadata map to set
     */
    public void setServerInfo(WorldId worldId, int x, int y, int z, Map<String, String> serverInfo) {
        WorldId lookupWorldId = worldId.toBaseWorldId();
        WWorld world = worldService
                .getByWorldId(lookupWorldId.getId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));

        String chunkKey = world.getChunkKey(x, z);
        WChunk chunk = find(lookupWorldId, chunkKey)
                .orElseThrow(() -> new IllegalArgumentException("Chunk not found: " + chunkKey));

        String coordinate = x + "," + y + "," + z;
        Map<String, Map<String, String>> infoServerMap = chunk.getInfoServer();
        if (infoServerMap == null) {
            infoServerMap = new HashMap<>();
            chunk.setInfoServer(infoServerMap);
        }
        infoServerMap.put(coordinate, new HashMap<>(serverInfo));
        chunk.touchUpdate();
        repository.save(chunk);
        log.debug("Set server info for block: worldId={}, pos=({},{},{}), info={}", worldId, x, y, z, serverInfo);
    }

    /**
     * Remove server info for a specific block position.
     *
     * @param worldId World identifier
     * @param x Block x coordinate (world coordinates)
     * @param y Block y coordinate (world coordinates)
     * @param z Block z coordinate (world coordinates)
     */
    public void removeServerInfo(WorldId worldId, int x, int y, int z) {
        WorldId lookupWorldId = worldId.toBaseWorldId();
        WWorld world = worldService
                .getByWorldId(lookupWorldId.getId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));

        String chunkKey = world.getChunkKey(x, z);
        WChunk chunk = find(lookupWorldId, chunkKey)
                .orElseThrow(() -> new IllegalArgumentException("Chunk not found: " + chunkKey));

        if (chunk.getInfoServer() == null) {
            return;
        }

        String coordinate = x + "," + y + "," + z;
        chunk.getInfoServer().remove(coordinate);
        if (chunk.getInfoServer().isEmpty()) {
            chunk.setInfoServer(null);
        }
        chunk.touchUpdate();
        repository.save(chunk);
        log.debug("Removed server info for block: worldId={}, pos=({},{},{})", worldId, x, y, z);
    }

    /**
     * Find all distinct storageIds for a given world.
     * Returns a list of unique storageId values from WChunk documents.
     *
     * @param worldId World identifier
     * @return List of distinct storageIds (excludes null values)
     */
    @Override
    public List<String> findDistinctStorageIds(WorldId worldId) {
        var lookupWorld = worldId.toBaseWorldId();
        var query = new Query(Criteria.where("worldId").is(lookupWorld.getId()));
        return mongoTemplate.findDistinct(query, "storageId", WChunk.class, String.class);
    }

    /**
     * Find all chunk metadata for a world (no data loading).
     */
    public List<WChunk> findChunksByWorldId(String worldId) {
        return repository.findByWorldId(worldId);
    }

    /**
     * Delete ALL chunks of a world, including their external storage and the
     * associated WChunkInfo documents. Owner-level bulk operation so callers do
     * not touch WChunk/WChunkInfo repositories directly (data ownership) and
     * WChunkInfo is not left orphaned.
     *
     * @return number of deleted chunks
     */
    @Transactional
    public int deleteAllByWorldId(String worldId) {
        List<WChunk> chunks = repository.findByWorldId(worldId);
        for (WChunk chunk : chunks) {
            if (chunk.getStorageId() != null) {
                safeDeleteExternal(storageService, chunk.getStorageId());
            }
        }
        repository.deleteAll(chunks);
        chunkInfoRepository.deleteByWorldId(worldId);
        log.info("Deleted {} chunks (incl. storage + chunk-info) for world {}", chunks.size(), worldId);
        return chunks.size();
    }

    /**
     * Distinct world IDs that have chunks (owner-level; avoids callers querying
     * the WChunk collection directly).
     */
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WChunk.class, String.class);
    }

    /**
     * Duplicate ALL chunks of a source world to a target world, including their
     * external storage data. Owner-level bulk operation so callers do not touch
     * the WChunk repository directly (data ownership).
     * <p>
     * For each source chunk a new WChunk document is created carrying the same
     * chunk key, compression flag and server-info; if the source chunk references
     * external storage it is duplicated via {@link StorageService#duplicate} and
     * the new storage id is assigned to the copy.
     *
     * @param sourceWorldId world id to copy chunks from
     * @param targetWorldId world id to copy chunks to (must already exist)
     * @return number of duplicated chunks
     */
    @Transactional
    public int duplicateToWorld(String sourceWorldId, String targetWorldId) {
        List<WChunk> sourceChunks = repository.findByWorldId(sourceWorldId);
        log.info("Found {} chunks in source world {}", sourceChunks.size(), sourceWorldId);

        int duplicatedCount = 0;
        int storageCount = 0;

        for (WChunk sourceChunk : sourceChunks) {
            WChunk targetChunk = WChunk.builder()
                    .worldId(targetWorldId)
                    .chunk(sourceChunk.getChunk())
                    .compressed(sourceChunk.isCompressed())
                    .infoServer(sourceChunk.getInfoServer())
                    .build();

            // Duplicate storage data if present
            if (sourceChunk.getStorageId() != null) {
                String newStorageId = storageService.duplicate(sourceChunk.getStorageId(), targetWorldId);
                targetChunk.setStorageId(newStorageId);
                storageCount++;
            }

            targetChunk.touchCreate();
            repository.save(targetChunk);
            duplicatedCount++;
        }

        log.info(
                "Duplicated {} chunks (including {} storage items) from world {} to {}",
                duplicatedCount,
                storageCount,
                sourceWorldId,
                targetWorldId);
        return duplicatedCount;
    }

    /**
     * Search chunk metadata by chunk key substring.
     */
    public List<WChunk> findChunksByWorldIdAndQuery(String worldId, String query) {
        return repository.findByWorldIdAndChunkContaining(worldId, query);
    }

    /**
     * Find single chunk metadata by world and chunk key.
     */
    public Optional<WChunk> findChunkByWorldIdAndKey(String worldId, String chunkKey) {
        return findNewest(worldId, chunkKey);
    }

    // --- WChunkInfo management ---

    /**
     * Get chunk info (block groups and layers) for a chunk.
     */
    @Transactional(readOnly = true)
    public Optional<WChunkInfo> getChunkInfo(WorldId worldId, String chunkKey) {
        var lookupWorld = worldId.toBaseWorldId();
        return chunkInfoRepository.findByWorldIdAndChunk(lookupWorld.getId(), chunkKey);
    }

    /**
     * Get chunk info filtered by epoch.
     */
    @Transactional(readOnly = true)
    public Optional<WChunkInfo> getChunkInfo(WorldId worldId, String chunkKey, int epoch) {
        var lookupWorld = worldId.toBaseWorldId();
        return chunkInfoRepository.findByWorldIdAndChunkAndEpochesContaining(lookupWorld.getId(), chunkKey, epoch);
    }

    /**
     * Save or update WChunkInfo with block group and layer data.
     * Called by WLayerOverlayService during chunk generation where layer context is available.
     * If saving fails (e.g. document too large), the error is logged and any existing
     * WChunkInfo for this chunk is deleted to avoid stale data. The chunk generation
     * process is NOT interrupted.
     */
    public void saveChunkInfo(
            String worldId,
            String chunkKey,
            List<Integer> epoches,
            Map<String, String> blockGroups,
            Map<String, String> blockLayers) {
        try {
            WChunkInfo info = chunkInfoRepository
                    .findByWorldIdAndChunk(worldId, chunkKey)
                    .orElseGet(() -> {
                        WChunkInfo neu = WChunkInfo.builder()
                                .worldId(worldId)
                                .chunk(chunkKey)
                                .build();
                        neu.touchCreate();
                        return neu;
                    });

            info.setEpoches(epoches != null ? epoches : List.of());
            info.setBlockGroups(blockGroups);
            info.setBlockLayers(blockLayers);
            info.touchUpdate();
            chunkInfoRepository.save(info);
        } catch (Exception e) {
            log.error("Failed to save WChunkInfo for chunk {} world={}, deleting stale info", chunkKey, worldId, e);
            try {
                chunkInfoRepository.deleteByWorldIdAndChunk(worldId, chunkKey);
            } catch (Exception deleteEx) {
                log.error("Failed to delete stale WChunkInfo for chunk {} world={}", chunkKey, worldId, deleteEx);
            }
        }
    }

    // ==================== EPOCH MANAGEMENT (data ownership) ====================

    /**
     * Validate epoch consistency for this world's chunk documents.
     */
    public EpochProcessResult validateEpochs(String worldId, List<WEpochMeta> epochMetas) {
        return EpochArrayHelper.validate(mongoTemplate, WChunk.class, "chunk", worldId, epochMetas);
    }

    /**
     * Propagate a new epoch by copying it into documents that hold the source epoch.
     */
    public EpochProcessResult createEpoch(String worldId, int sourceEpoch, int newEpoch) {
        return EpochArrayHelper.create(mongoTemplate, WChunk.class, "chunk", worldId, sourceEpoch, newEpoch);
    }

    /**
     * Remove an epoch from all of this world's chunk documents.
     */
    public EpochProcessResult deleteEpoch(String worldId, int epoch) {
        return EpochArrayHelper.delete(mongoTemplate, WChunk.class, "chunk", worldId, epoch);
    }
}
