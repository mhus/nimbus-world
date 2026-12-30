package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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

    /** Column in world coordinates. */
    public record TerrainColumn(int x, int z) {}

    /** @param commits number of commits the columns were changed by */
    public record ChangedColumns(Set<TerrainColumn> columns, int commits) {}

    /**
     * Remember the changes of one chunk, call it before they are written.
     *
     * @param source program that changes the terrain, null if a user changes it
     */
    @Transactional
    public void record(
            String worldId,
            String layerDataId,
            String commitId,
            String source,
            String chunkKey,
            List<TerrainBlockChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        repository.save(WLayerTerrainChange.builder()
                .worldId(worldId)
                .layerDataId(layerDataId)
                .commitId(commitId)
                .source(source)
                .chunkKey(chunkKey)
                .blockCount(changes.size())
                .bounds(boundsOf(changes))
                .data(compress(changes))
                .columns(columnsOf(changes))
                .createdAt(Instant.now())
                .build());
    }

    /** Drop the blocks of the oldest commits of a layer. The columns that users changed stay known. */
    @Transactional
    public void prune(String layerDataId) {
        List<String> outdated = findCommits(layerDataId).stream()
                .skip(MAX_COMMITS_PER_LAYER)
                .map(TerrainCommit::commitId)
                .toList();
        for (String commitId : outdated) {
            for (WLayerTerrainChange change : repository.findByCommitId(commitId)) {
                if (change.getSource() != null) {
                    repository.delete(change);
                    continue;
                }
                change.setColumns(findColumns(change));
                change.setData(null);
                change.setOutdated(true);
                repository.save(change);
            }
        }
    }

    /** Commits of a layer that can be undone, latest first. */
    @Transactional(readOnly = true)
    public List<TerrainCommit> findCommits(String layerDataId) {
        Query query = new Query(
                Criteria.where("layerDataId").is(layerDataId).and("outdated").ne(true));
        query.fields().exclude("data", "columns");
        return mongoTemplate.find(query, WLayerTerrainChange.class).stream()
                .collect(Collectors.groupingBy(WLayerTerrainChange::getCommitId))
                .values()
                .stream()
                .map(WLayerTerrainChangeService::toCommit)
                .sorted(Comparator.comparing(TerrainCommit::changedAt).reversed())
                .toList();
    }

    /**
     * Columns that users changed, however long ago. Changes by programs are left out.
     *
     * @param since only later changes
     * @param area  only chunks with changes in this area, the height is ignored
     */
    @Transactional(readOnly = true)
    public ChangedColumns findChangedColumns(String layerDataId, Instant since, Bounds area) {
        Query query = new Query(Criteria.where("layerDataId")
                .is(layerDataId)
                .and("source")
                .is(null)
                .and("createdAt")
                .gt(since)
                .and("bounds.minX")
                .lte(area.maxX())
                .and("bounds.maxX")
                .gte(area.minX())
                .and("bounds.minZ")
                .lte(area.maxZ())
                .and("bounds.maxZ")
                .gte(area.minZ()));
        Set<TerrainColumn> columns = new HashSet<>();
        Set<String> commits = new HashSet<>();
        for (WLayerTerrainChange change : mongoTemplate.find(query, WLayerTerrainChange.class)) {
            commits.add(change.getCommitId());
            int[] positions = findColumns(change);
            for (int i = 0; i < positions.length; i += 2) {
                columns.add(new TerrainColumn(positions[i], positions[i + 1]));
            }
        }
        return new ChangedColumns(columns, commits.size());
    }

    /** Older changes were stored without columns. */
    private int[] findColumns(WLayerTerrainChange change) {
        if (change.getColumns() != null) {
            return change.getColumns();
        }
        return change.getData() == null ? new int[0] : columnsOf(decompress(change.getData()));
    }

    private static int[] columnsOf(List<TerrainBlockChange> changes) {
        return changes.stream()
                .map(change -> new TerrainColumn(
                        change.position().getX(), change.position().getZ()))
                .distinct()
                .flatMapToInt(column -> IntStream.of(column.x(), column.z()))
                .toArray();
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
