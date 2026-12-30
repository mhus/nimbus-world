package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.EditDraftService.DraftBlock;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Server info of blocks, it says what a block does when a player uses it, e.g. a door. It belongs to the block in its
 * layer: the server info of a chunk is made of it whenever the chunk is generated. All changes are drafts.
 */
@Service
@RequiredArgsConstructor
public class BlockServerInfoService {

    private final WLayerService layerService;
    private final EditDraftService draftService;

    /**
     * @param model model of the block, null if it belongs to none
     * @param epoch epoch of the draft
     * @param draft true if the block is not committed, players do not have it yet
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ServerInfoState(
            String layer,
            String model,
            int epoch,
            boolean draft,
            String block,
            boolean interactive,
            Map<String, String> serverInfo) {}

    private record Place(WLayer layer, String model, int epoch, boolean draft, LayerBlock block) {}

    /** Server info of the visible block at a position, with its draft if there is one. */
    public ServerInfoState find(String worldId, int x, int y, int z, Integer epoch) {
        return toState(requirePlace(worldId, position(x, y, z), epoch));
    }

    /**
     * Draft to replace the server info of the visible block at a position.
     *
     * @param serverInfo  empty to remove it
     * @param interactive true if players can select the block to use it, not needed if it only reacts to a collision
     */
    public ServerInfoState set(
            String worldId, int x, int y, int z, Map<String, String> serverInfo, boolean interactive, Integer epoch) {
        Place place = requirePlace(worldId, position(x, y, z), epoch);
        LayerBlock changed = withServerInfo(place.block(), serverInfo, interactive);
        draftService.write(place.layer(), place.epoch(), place.model(), List.of(changed));
        return toState(new Place(place.layer(), place.model(), place.epoch(), true, changed));
    }

    private Place requirePlace(String worldId, Vector3Int position, Integer epoch) {
        String baseWorldId = WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId()
                .getId();
        Place stored = findStored(baseWorldId, position, epoch);
        int draftEpoch = stored == null ? epoch == null ? 0 : epoch : stored.epoch();
        Place place = findDraft(baseWorldId, position, draftEpoch, stored);
        if (place == null || BlockUtil.isAirType(place.block().getBlock().getBlockTypeId())) {
            throw new IllegalArgumentException("No block at " + TypeUtil.toStringWorldCoord(position));
        }
        return place;
    }

    private Place findStored(String worldId, Vector3Int position, Integer epoch) {
        WLayerService.BlockOrigin origin =
                layerService.findBlockOrigin(worldId, position.getX(), position.getY(), position.getZ());
        if (origin == null) {
            return null;
        }
        WLayer layer = origin.layer();
        ModelEditService.requireEpoch(layer, epoch);
        if (layer.getLayerType() == LayerType.MODEL && origin.model() == null) {
            throw new IllegalArgumentException("The model of the block at " + TypeUtil.toStringWorldCoord(position)
                    + " in layer " + layer.getName() + " is unknown");
        }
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

    private static LayerBlock withServerInfo(LayerBlock source, Map<String, String> serverInfo, boolean interactive) {
        BlockMetadata current = source.getBlock().getMetadata();
        BlockMetadata metadata = new BlockMetadata();
        if (current != null) {
            metadata.setId(current.getId());
            metadata.setTitle(current.getTitle());
            metadata.setGroupId(current.getGroupId());
            metadata.setClient(current.getClient());
        }
        if (!serverInfo.isEmpty()) {
            metadata.setServer(new TreeMap<>(serverInfo));
            metadata.setInteractive(interactive ? Boolean.TRUE : null);
        }
        Block block = BlockUtil.cloneBlock(source.getBlock());
        block.setPosition(source.getBlock().getPosition());
        block.setMetadata(metadata.equals(new BlockMetadata()) ? null : metadata);
        return withBlock(source, block);
    }

    private static LayerBlock withBlock(LayerBlock source, Block block) {
        return LayerBlock.builder()
                .block(block)
                .metadata(source.getMetadata())
                .group(source.getGroup())
                .build();
    }

    private static ServerInfoState toState(Place place) {
        Block block = place.block().getBlock();
        BlockMetadata metadata = block.getMetadata();
        return new ServerInfoState(
                place.layer().getName(),
                place.model(),
                place.epoch(),
                place.draft(),
                block.getBlockTypeId(),
                metadata != null && Boolean.TRUE.equals(metadata.getInteractive()),
                metadata == null || metadata.getServer() == null ? Map.of() : metadata.getServer());
    }

    private static Vector3Int position(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
