package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Replaces chunks of a GROUND layer as one commit that can be undone, see {@link GroundEditService}. */
@Service
@RequiredArgsConstructor
public class TerrainCommitService {

    private final WLayerService layerService;
    private final WLayerTerrainChangeService changeService;
    private final EditDraftService draftService;
    private final LayerWriteLock writeLock;

    /** Changed blocks and chunks, both 0 if everything was like that before. */
    public record CommitResult(int blocks, int chunks) {}

    /**
     * Write the chunks that differ from the stored ones and mark them for rendering.
     *
     * @param source program that writes, null if a user changes the terrain
     * @param chunks calculates the new content by chunk key, it runs while nobody else can write the layer
     */
    public CommitResult commit(WLayer layer, String source, Supplier<Map<String, LayerChunkData>> chunks) {
        return writeLock.call(layer.getWorldId(), layer.getLayerDataId(), () -> write(layer, source, chunks.get()));
    }

    /** What {@link #commit} would do. @param conflict why it would be refused, null if it would not */
    public record CommitPreview(CommitResult result, String conflict) {}

    public CommitPreview preview(WLayer layer, Map<String, LayerChunkData> chunks) {
        Map<String, List<TerrainBlockChange>> changes = findChanges(layer, chunks);
        return new CommitPreview(
                toResult(changes), findDraftConflict(layer, changes).orElse(null));
    }

    private CommitResult write(WLayer layer, String source, Map<String, LayerChunkData> chunks) {
        Map<String, List<TerrainBlockChange>> changes = findChanges(layer, chunks);
        requireNoDraft(layer, changes);
        String commitId = UUID.randomUUID().toString();
        changes.forEach((chunkKey, chunkChanges) -> {
            // Recorded first, so that a commit that fails halfway can be undone
            changeService.record(layer.getWorldId(), layer.getLayerDataId(), commitId, source, chunkKey, chunkChanges);
            layerService.saveTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey, chunks.get(chunkKey));
        });
        changeService.prune(layer.getLayerDataId());
        return toResult(changes);
    }

    void requireNoDraft(WLayer layer, Map<String, List<TerrainBlockChange>> changes) {
        findDraftConflict(layer, changes).ifPresent(conflict -> {
            throw new IllegalArgumentException(conflict);
        });
    }

    /** A draft on top of the changed blocks was made for the ground as it is now. */
    private Optional<String> findDraftConflict(WLayer layer, Map<String, List<TerrainBlockChange>> changes) {
        Set<Vector3Int> positions = changes.values().stream()
                .flatMap(List::stream)
                .map(TerrainBlockChange::position)
                .collect(Collectors.toSet());
        List<Integer> epoches =
                layer.getEpoches() == null || layer.getEpoches().isEmpty() ? List.of(0) : layer.getEpoches();
        for (int epoch : epoches) {
            if (draftService.findBlocks(layer, epoch, "").keySet().stream().anyMatch(positions::contains)) {
                return Optional.of("Uncommitted blocks in epoch " + epoch
                        + " cover the change. Use draft_commit or draft_discard first");
            }
        }
        return Optional.empty();
    }

    private static CommitResult toResult(Map<String, List<TerrainBlockChange>> changes) {
        return new CommitResult(changes.values().stream().mapToInt(List::size).sum(), changes.size());
    }

    /** Changes by chunk key, without the chunks that stay the same. */
    private Map<String, List<TerrainBlockChange>> findChanges(WLayer layer, Map<String, LayerChunkData> chunks) {
        Map<String, List<TerrainBlockChange>> changes = new LinkedHashMap<>();
        chunks.forEach((chunkKey, chunk) -> {
            List<TerrainBlockChange> chunkChanges = findChanges(layer, chunkKey, chunk);
            if (!chunkChanges.isEmpty()) {
                changes.put(chunkKey, chunkChanges);
            }
        });
        return changes;
    }

    private List<TerrainBlockChange> findChanges(WLayer layer, String chunkKey, LayerChunkData chunk) {
        Map<Vector3Int, LayerBlock> before = layerService
                .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey)
                .map(TerrainCommitService::byPosition)
                .orElseGet(Map::of);
        Map<Vector3Int, LayerBlock> after = byPosition(chunk);
        List<TerrainBlockChange> changes = new ArrayList<>();
        before.forEach((position, block) -> {
            if (!after.containsKey(position)) {
                changes.add(new TerrainBlockChange(position, block, null));
            }
        });
        after.forEach((position, block) -> {
            LayerBlock old = before.get(position);
            if (!block.equals(old)) {
                changes.add(new TerrainBlockChange(position, old, block));
            }
        });
        return changes;
    }

    private static Map<Vector3Int, LayerBlock> byPosition(LayerChunkData chunk) {
        Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        chunk.getBlocks().stream()
                .filter(block -> block.getBlock() != null && block.getBlock().getPosition() != null)
                .forEach(block -> blocks.put(block.getBlock().getPosition(), block));
        return blocks;
    }
}
