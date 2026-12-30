package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Makes blocks places where players can drop an item they hold. All changes are drafts. */
@Service
@RequiredArgsConstructor
public class DropPlaceService {

    private final VisibleBlockService blockService;

    /** Where the item lies next to the block. */
    @RequiredArgsConstructor
    public enum Location {
        TOP(0, 1, 0),
        BOTTOM(0, -1, 0),
        LEFT(-1, 0, 0),
        RIGHT(1, 0, 0),
        FRONT(0, 0, 1),
        BACK(0, 0, -1);

        private final int dx;
        private final int dy;
        private final int dz;

        private BlockPosition of(BlockPosition block) {
            return new BlockPosition(block.x() + dx, block.y() + dy, block.z() + dz);
        }
    }

    /**
     * @param location   null for the top
     * @param category   parameter category of the items that can be dropped, null for all
     * @param serverInfo more parameters of the action
     */
    public record Options(Location location, String category, String sound, Map<String, String> serverInfo) {}

    /** @param item place where the item will lie */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DropPlace(
            BlockPosition position,
            BlockPosition item,
            String block,
            String layer,
            String model,
            int epoch,
            Map<String, String> serverInfo) {}

    /**
     * Draft to make the blocks at these positions drop places.
     *
     * @throws IllegalArgumentException if a block is missing or a block is where the item would lie, nothing is
     *                                  changed then
     */
    public List<DropPlace> set(String worldId, List<BlockPosition> positions, Options options, Integer epoch) {
        if (positions.isEmpty()) {
            throw new IllegalArgumentException("At least one position is needed");
        }
        Location location = options.location() == null ? Location.TOP : options.location();
        Map<String, String> serverInfo = serverInfoOf(location, options);
        List<Change> changes = new ArrayList<>();
        for (BlockPosition position : positions) {
            Place place = blockService.require(worldId, ModelEditService.toVector(position), epoch);
            BlockPosition item = location.of(position);
            blockService.find(worldId, ModelEditService.toVector(item), epoch).ifPresent(above -> {
                throw new IllegalArgumentException(
                        "Block " + above.block().getBlock().getBlockTypeId() + " is where the item would lie: "
                                + item.x() + "," + item.y() + "," + item.z());
            });
            changes.add(new Change(
                    place, BlockServerInfoService.withServerInfo(place.block().getBlock(), serverInfo, true)));
        }
        return blockService.draft(changes).stream()
                .map(place -> toDropPlace(place, location))
                .toList();
    }

    private static Map<String, String> serverInfoOf(Location location, Options options) {
        Map<String, String> serverInfo = new TreeMap<>();
        serverInfo.put("location", location.name().toLowerCase(Locale.ROOT));
        if (StringUtils.isNotBlank(options.category())) {
            serverInfo.put("category", options.category());
        }
        if (StringUtils.isNotBlank(options.sound())) {
            serverInfo.put("sound", options.sound());
        }
        if (options.serverInfo() != null) {
            serverInfo.putAll(options.serverInfo());
        }
        serverInfo.put("action", "drop.item");
        // Otherwise the item in the hand is used, e.g. an apple is eaten
        serverInfo.put("forceAction", "true");
        return serverInfo;
    }

    private static DropPlace toDropPlace(Place place, Location location) {
        Vector3Int vector = place.block().getBlock().getPosition();
        BlockPosition position = new BlockPosition(vector.getX(), vector.getY(), vector.getZ());
        return new DropPlace(
                position,
                location.of(position),
                place.block().getBlock().getBlockTypeId(),
                place.layer().getName(),
                place.model(),
                place.epoch(),
                place.block().getBlock().getMetadata().getServer());
    }
}
