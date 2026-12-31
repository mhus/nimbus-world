package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.EditDraftService.DraftBlock;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Finds the layer and the model of the blocks that are visible in a world and drafts changes of them there. */
@Service
@RequiredArgsConstructor
class VisibleBlockService {

    private final WLayerService layerService;
    private final EditDraftService draftService;

    /**
     * @param model model of the block, null if it belongs to none
     * @param draft true if the block is not committed
     * @param block block at its position in the world
     */
    record Place(WLayer layer, String model, int epoch, boolean draft, LayerBlock block) {}

    record Change(Place place, Block block) {}

    private record Target(String layerDataId, String model) {}

    /**
     * The block that is visible at a position, with its draft if there is one.
     *
     * @throws IllegalArgumentException if there is none
     */
    Place require(String worldId, Vector3Int position, Integer epoch) {
        return find(worldId, position, epoch)
                .orElseThrow(
                        () -> new IllegalArgumentException("No block at " + TypeUtil.toStringWorldCoord(position)));
    }

    /** Like {@link #require}, empty if there is no block. */
    Optional<Place> find(String worldId, Vector3Int position, Integer epoch) {
        String baseWorldId = baseWorldId(worldId);
        Place stored = findStored(baseWorldId, position, epoch);
        int draftEpoch = stored == null ? epoch == null ? 0 : epoch : stored.epoch();
        Place place = findDraft(baseWorldId, position, draftEpoch, stored);
        if (place != null
                && !place.draft()
                && place.model() == null
                && place.layer().getLayerType() == LayerType.MODEL) {
            throw new IllegalArgumentException("The model of the block at " + TypeUtil.toStringWorldCoord(position)
                    + " in layer " + place.layer().getName() + " is unknown");
        }
        return Optional.ofNullable(place)
                .filter(found -> !BlockUtil.isAirType(found.block().getBlock().getBlockTypeId()));
    }

    /**
     * Draft changed blocks at the places they come from.
     *
     * @return their places afterwards, in the same order
     */
    List<Place> draft(List<Change> changes) {
        List<Place> drafted = changes.stream()
                .map(change -> new Place(
                        change.place().layer(),
                        change.place().model(),
                        change.place().epoch(),
                        true,
                        withBlock(change.place().block(), change.block())))
                .toList();
        Map<Target, List<Place>> targets = drafted.stream()
                .collect(Collectors.groupingBy(
                        place -> new Target(place.layer().getLayerDataId(), place.model()),
                        LinkedHashMap::new,
                        Collectors.toList()));
        targets.values().forEach(places -> {
            Place first = places.getFirst();
            draftService.write(
                    first.layer(),
                    first.epoch(),
                    first.model(),
                    places.stream().map(Place::block).toList());
        });
        return drafted;
    }

    private static String baseWorldId(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId()
                .getId();
    }

    private Place findStored(String worldId, Vector3Int position, Integer epoch) {
        WLayerService.BlockOrigin origin =
                layerService.findBlockOrigin(worldId, position.getX(), position.getY(), position.getZ(), epoch);
        if (origin == null) {
            return null;
        }
        WLayer layer = origin.layer();
        ModelEditService.requireEpoch(layer, epoch);
        LayerBlock block = origin.layerBlock();
        if (origin.terrain() == null && origin.model() != null) {
            // Taken from the model itself, there it has the position in the model
            block = withBlock(block, ModelTransform.of(origin.model()).toWorld(block.getBlock()));
        }
        String model = origin.model() == null ? null : origin.model().getName();
        return new Place(layer, model, ModelEditService.epochOf(layer, epoch), false, block);
    }

    /** Draft that covers the stored block, otherwise the stored one. */
    private Place findDraft(String worldId, Vector3Int position, int epoch, Place stored) {
        for (WLayer layer : layerService.findByWorldId(worldId, epoch).reversed()) {
            boolean storedLayer = stored != null
                    && layer.getLayerDataId() != null
                    && layer.getLayerDataId().equals(stored.layer().getLayerDataId());
            Optional<DraftBlock> draft = !layer.isEnabled() || layer.getLayerDataId() == null
                    ? Optional.empty()
                    : draftService.findBlock(layer, epoch, position);
            if (draft.isPresent()) {
                return new Place(
                        layer, draft.get().model(), epoch, true, draft.get().block());
            }
            if (storedLayer) {
                return stored;
            }
        }
        return stored;
    }

    private static LayerBlock withBlock(LayerBlock source, Block block) {
        return LayerBlock.builder()
                .block(block)
                .metadata(source.getMetadata())
                .group(source.getGroup())
                .build();
    }
}
