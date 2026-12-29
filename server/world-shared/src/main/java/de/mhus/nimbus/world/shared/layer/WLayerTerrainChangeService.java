package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Keeps the last commits of each GROUND layer. */
@Service
@RequiredArgsConstructor
public class WLayerTerrainChangeService {

    static final int MAX_COMMITS_PER_LAYER = 30;

    private static final TypeReference<List<TerrainBlockChange>> BLOCKS = new TypeReference<>() {};

    private final WLayerTerrainChangeRepository repository;
    private final MongoTemplate mongoTemplate;
    private final ObjectMapper objectMapper;

    /** Changes that were made together, over all chunks. */
    public record TerrainCommit(String commitId, Instant changedAt, int blocks, int chunks, Bounds bounds) {}

    /** Remember the changes of one chunk, call it before they are written. */
    @Transactional
    public void record(
            String worldId, String layerDataId, String commitId, String chunkKey, List<TerrainBlockChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        repository.save(WLayerTerrainChange.builder()
                .worldId(worldId)
                .layerDataId(layerDataId)
                .commitId(commitId)
                .chunkKey(chunkKey)
                .blockCount(changes.size())
                .bounds(boundsOf(changes))
                .data(compress(changes))
                .createdAt(Instant.now())
                .build());
    }

    /** Drop the oldest commits of a layer. */
    @Transactional
    public void prune(String layerDataId) {
        List<String> outdated = findCommits(layerDataId).stream()
                .skip(MAX_COMMITS_PER_LAYER)
                .map(TerrainCommit::commitId)
                .toList();
        if (!outdated.isEmpty()) {
            repository.deleteByCommitIdIn(outdated);
        }
    }

    /** Commits of a layer, latest first. */
    @Transactional(readOnly = true)
    public List<TerrainCommit> findCommits(String layerDataId) {
        Query query = new Query(Criteria.where("layerDataId").is(layerDataId));
        query.fields().exclude("data");
        return mongoTemplate.find(query, WLayerTerrainChange.class).stream()
                .collect(Collectors.groupingBy(WLayerTerrainChange::getCommitId))
                .values()
                .stream()
                .map(WLayerTerrainChangeService::toCommit)
                .sorted(Comparator.comparing(TerrainCommit::changedAt).reversed())
                .toList();
    }

    /** Changed blocks of a commit by chunk key. */
    @Transactional(readOnly = true)
    public Map<String, List<TerrainBlockChange>> loadBlocks(String commitId) {
        return repository.findByCommitId(commitId).stream()
                .collect(Collectors.toMap(WLayerTerrainChange::getChunkKey, change -> decompress(change.getData())));
    }

    @Transactional
    public void delete(String commitId) {
        repository.deleteByCommitIdIn(List.of(commitId));
    }

    @Transactional
    public void deleteByLayerDataId(String layerDataId) {
        repository.deleteByLayerDataId(layerDataId);
    }

    private static TerrainCommit toCommit(List<WLayerTerrainChange> chunks) {
        return new TerrainCommit(
                chunks.getFirst().getCommitId(),
                chunks.stream()
                        .map(WLayerTerrainChange::getCreatedAt)
                        .max(Comparator.naturalOrder())
                        .orElseThrow(),
                chunks.stream().mapToInt(WLayerTerrainChange::getBlockCount).sum(),
                chunks.size(),
                chunks.stream()
                        .map(WLayerTerrainChange::getBounds)
                        .reduce(WLayerTerrainChangeService::join)
                        .orElseThrow());
    }

    private static Bounds boundsOf(List<TerrainBlockChange> changes) {
        return changes.stream()
                .map(TerrainBlockChange::position)
                .map(WLayerTerrainChangeService::boundsOf)
                .reduce(WLayerTerrainChangeService::join)
                .orElseThrow();
    }

    private static Bounds boundsOf(Vector3Int position) {
        return new Bounds(
                position.getX(), position.getY(), position.getZ(), position.getX(), position.getY(), position.getZ());
    }

    private static Bounds join(Bounds first, Bounds second) {
        return new Bounds(
                Math.min(first.minX(), second.minX()),
                Math.min(first.minY(), second.minY()),
                Math.min(first.minZ(), second.minZ()),
                Math.max(first.maxX(), second.maxX()),
                Math.max(first.maxY(), second.maxY()),
                Math.max(first.maxZ(), second.maxZ()));
    }

    private byte[] compress(List<TerrainBlockChange> changes) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
            gzip.write(objectMapper.writeValueAsBytes(changes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return buffer.toByteArray();
    }

    private List<TerrainBlockChange> decompress(byte[] data) {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return objectMapper.readValue(gzip, BLOCKS);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
