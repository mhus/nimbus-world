package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import java.util.List;
import java.util.Map;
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

    private final VisibleBlockService blockService;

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

    /** Server info of the visible block at a position, with its draft if there is one. */
    public ServerInfoState find(String worldId, int x, int y, int z, Integer epoch) {
        return toState(blockService.require(worldId, position(x, y, z), epoch));
    }

    /**
     * Draft to replace the server info of the visible block at a position.
     *
     * @param serverInfo  empty to remove it
     * @param interactive true if players can select the block to use it, not needed if it only reacts to a collision
     */
    public ServerInfoState set(
            String worldId, int x, int y, int z, Map<String, String> serverInfo, boolean interactive, Integer epoch) {
        Place place = blockService.require(worldId, position(x, y, z), epoch);
        Block changed = withServerInfo(place.block().getBlock(), serverInfo, interactive);
        return toState(blockService.draft(List.of(new Change(place, changed))).getFirst());
    }

    /** Copy of the block with this server info, empty for none. */
    static Block withServerInfo(Block source, Map<String, String> serverInfo, boolean interactive) {
        BlockMetadata current = source.getMetadata();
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
        Block block = BlockUtil.cloneBlock(source);
        block.setPosition(source.getPosition());
        block.setMetadata(metadata.equals(new BlockMetadata()) ? null : metadata);
        return block;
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
