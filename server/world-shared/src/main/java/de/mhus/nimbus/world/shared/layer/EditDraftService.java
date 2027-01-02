package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Uncommitted blocks of the editors of a world. They are kept in the edit cache of
 * the editor instance of an epoch, where editors see them as an overlay and players
 * do not. A commit writes them into their layer.
 */
@Service
@RequiredArgsConstructor
public class EditDraftService {

    private final WEditCacheService cacheService;
    private final WEditCacheDirtyService dirtyService;
    private final WLayerService layerService;
    private final WWorldService worldService;

    /**
     * Uncommitted blocks of one model or of a GROUND layer.
     *
     * @param model null for blocks without a model
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DraftInfo(String layer, String model, int blocks, Instant createdAt, Instant modifiedAt) {}

    /** @param model null for a block without a model */
    record DraftBlock(String model, LayerBlock block) {}

    /** Drafts of all editors in an epoch, those of a person as well as those of a tool. */
    public List<DraftInfo> list(String worldId, int epoch) {
        List<DraftInfo> drafts = new ArrayList<>();
        for (WLayer layer : layerService.findByWorldId(worldId)) {
            if (layer.getLayerDataId() != null) {
                drafts.addAll(list(layer, epoch));
            }
        }
        return drafts;
    }

    /**
     * Write all drafts of a layer into it.
     *
     * @return what was written
     */
    public List<DraftInfo> commit(String worldId, String layerName, int epoch) {
        WLayer layer = requireLayer(worldId, layerName, epoch);
        List<DraftInfo> drafts = list(layer, epoch);
        if (drafts.isEmpty()) {
            throw nothingToDo(layer, epoch);
        }
        dirtyService.applyChanges(instanceOf(layer, epoch), layer.getLayerDataId());
        return drafts;
    }

    /** Write some blocks of the draft of a model into the layer, the others stay uncommitted. */
    void commit(WLayer layer, int epoch, String model, Set<Vector3Int> positions) {
        dirtyService.applyChanges(instanceOf(layer, epoch), layer.getLayerDataId(), model, positions);
    }

    /**
     * Drop the drafts of a layer.
     *
     * @param model only the draft of this model, null for all
     * @return number of dropped blocks
     */
    public long discard(String worldId, String layerName, String model, int epoch) {
        WLayer layer = requireLayer(worldId, layerName, epoch);
        String instance = instanceOf(layer, epoch);
        long discarded = StringUtils.isBlank(model)
                ? dirtyService.discardChanges(instance, layer.getLayerDataId())
                : dirtyService.discardChanges(instance, layer.getLayerDataId(), model);
        if (discarded == 0) {
            throw nothingToDo(layer, epoch);
        }
        return discarded;
    }

    /** Uncommitted blocks of a layer by the name of their model, those without a model under an empty name. */
    Map<String, List<LayerBlock>> findBlocksByModel(WLayer layer, int epoch) {
        return entries(layer, epoch).stream()
                .collect(Collectors.groupingBy(
                        entry -> StringUtils.defaultString(entry.getModelName()),
                        Collectors.mapping(WEditCache::getBlock, Collectors.toList())));
    }

    /** Uncommitted blocks of a model by world position, air for removed ones. */
    Map<Vector3Int, LayerBlock> findBlocks(WLayer layer, int epoch, String model) {
        Map<Vector3Int, LayerBlock> blocks = new HashMap<>();
        findBlocksByModel(layer, epoch)
                .getOrDefault(model, List.of())
                .forEach(block -> blocks.put(block.getBlock().getPosition(), block));
        return blocks;
    }

    /** The content of a GROUND layer with its uncommitted blocks. */
    public DraftedTerrain openTerrain(WLayer layer, int epoch) {
        WWorld world = worldService
                .getByWorldId(layer.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + layer.getWorldId()));
        return new DraftedTerrain(
                layerService, layer, world, findBlocks(layer, epoch, "").values());
    }

    /** Uncommitted block of a layer at a position, air if it is removed. */
    Optional<DraftBlock> findBlock(WLayer layer, int epoch, Vector3Int position) {
        return entries(layer, epoch).stream()
                .filter(entry -> position.equals(entry.getBlock().getBlock().getPosition()))
                .findFirst()
                .map(entry -> new DraftBlock(StringUtils.trimToNull(entry.getModelName()), entry.getBlock()));
    }

    /**
     * Add blocks to the draft of a model and show them to the editors.
     *
     * @param blocks blocks at their world position, air to remove one
     */
    public void write(WLayer layer, int epoch, String model, Collection<LayerBlock> blocks) {
        cacheService.setAndSendBlocks(requireInstance(layer, epoch), layer.getLayerDataId(), model, blocks);
    }

    /** Move the draft of a model to another name. */
    void rename(WLayer layer, int epoch, String model, String newName) {
        cacheService.renameModel(requireInstance(layer, epoch), layer.getLayerDataId(), model, newName);
    }

    private WWorld requireInstance(WLayer layer, int epoch) {
        String instance = instanceOf(layer, epoch);
        return worldService
                .getByWorldId(instance)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + instance));
    }

    /** Take blocks out of the draft of a model, there the layer is as it was before. */
    void withdraw(WLayer layer, int epoch, String model, Set<Vector3Int> positions) {
        dirtyService.discardChanges(instanceOf(layer, epoch), layer.getLayerDataId(), model, positions);
    }

    private List<DraftInfo> list(WLayer layer, int epoch) {
        Map<String, List<WEditCache>> byModel = entries(layer, epoch).stream()
                .collect(Collectors.groupingBy(entry -> StringUtils.defaultString(entry.getModelName())));
        return byModel.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(draft -> new DraftInfo(
                        layer.getName(),
                        StringUtils.trimToNull(draft.getKey()),
                        draft.getValue().size(),
                        draft.getValue().stream()
                                .map(WEditCache::getCreatedAt)
                                .filter(Objects::nonNull)
                                .min(Instant::compareTo)
                                .orElse(null),
                        draft.getValue().stream()
                                .map(WEditCache::getModifiedAt)
                                .filter(Objects::nonNull)
                                .max(Instant::compareTo)
                                .orElse(null)))
                .toList();
    }

    private List<WEditCache> entries(WLayer layer, int epoch) {
        return cacheService.findByWorldIdAndLayerDataId(instanceOf(layer, epoch), layer.getLayerDataId());
    }

    /** The layer of the epoch, or one of other epochs: its drafts can still be discarded. */
    private WLayer requireLayer(String worldId, String layerName, int epoch) {
        return layerService
                .findByWorldIdAndName(worldId, layerName, epoch)
                .or(() -> layerService.findByWorldIdAndName(worldId, layerName))
                .filter(layer -> layer.getLayerDataId() != null)
                .orElseThrow(() -> new IllegalArgumentException("Layer not found in " + worldId + ": " + layerName));
    }

    private static IllegalArgumentException nothingToDo(WLayer layer, int epoch) {
        return new IllegalArgumentException(
                "No uncommitted blocks in layer " + layer.getName() + " in epoch " + epoch + ", see draft_status");
    }

    private static String instanceOf(WLayer layer, int epoch) {
        return WorldId.worldWithInstance(layer.getWorldId(), "e-" + epoch);
    }
}
