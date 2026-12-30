package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.world.ItemPlacementService;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemPositionService;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Items that lie in a world for the players to find. They belong to no layer, so there are no drafts of them: a change
 * is visible at once. Player instances start with the items of the world and keep their own changes.
 */
@Service
@RequiredArgsConstructor
public class ItemEditService {

    private final ItemPlacementService placementService;
    private final WItemPositionService positionService;
    private final WItemService itemService;
    private final VisibleBlockService blockService;

    /** @param position place of the item itself, the block below it carries it */
    public record ItemPlace(String item, BlockPosition position) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlacedItem(String item, String title, BlockPosition position) {}

    /**
     * Put items at places without a block.
     *
     * @param replace true to replace items that lie there
     * @throws IllegalArgumentException if an item is unknown or a place is not free, nothing is changed then
     */
    public List<PlacedItem> place(String worldId, List<ItemPlace> places, boolean replace, Integer epoch) {
        if (places.isEmpty()) {
            throw new IllegalArgumentException("At least one item is needed");
        }
        WorldId world = baseWorld(worldId);
        Set<BlockPosition> targets = new HashSet<>();
        Map<String, WItem> items = new LinkedHashMap<>();
        for (ItemPlace place : places) {
            items.computeIfAbsent(place.item(), name -> requireItem(world, name));
            if (!targets.add(place.position())) {
                throw new IllegalArgumentException(
                        "Two items for " + describe(place.position()) + ", a place holds one item");
            }
            requireFree(world, place.position(), replace, epoch);
        }
        return places.stream()
                .map(place -> {
                    Vector3Int position = ModelEditService.toVector(place.position());
                    if (replace) {
                        placementService.remove(world, position, epochOf(epoch));
                    }
                    return toPlacedItem(placementService
                            .place(world, items.get(place.item()), position, epochOf(epoch))
                            .getPublicData());
                })
                .toList();
    }

    /**
     * Take items away.
     *
     * @throws IllegalArgumentException if there is no item at one of the positions, nothing is changed then
     */
    public List<PlacedItem> remove(String worldId, List<BlockPosition> positions, Integer epoch) {
        WorldId world = baseWorld(worldId);
        positions.forEach(position -> requireItemAt(world, position, epoch));
        return positions.stream()
                .distinct()
                .flatMap(position ->
                        placementService.remove(world, ModelEditService.toVector(position), epochOf(epoch)).stream())
                .map(ItemEditService::toPlacedItem)
                .toList();
    }

    /**
     * Move an item to a place without a block or another item, it keeps its look.
     *
     * @throws IllegalArgumentException if there is no item or the place is not free
     */
    public PlacedItem move(String worldId, BlockPosition from, BlockPosition to, Integer epoch) {
        WorldId world = baseWorld(worldId);
        requireItemAt(world, from, epoch);
        requireFree(world, to, false, epoch);
        ItemBlockRef item = placementService
                .remove(world, ModelEditService.toVector(from), epochOf(epoch))
                .orElseThrow(() -> new IllegalArgumentException("No item at " + describe(from)));
        item.setPosition(TypeUtil.vector3((double) to.x(), to.y(), to.z()));
        return toPlacedItem(placementService.put(world, item, epochOf(epoch)).getPublicData());
    }

    /** @param item name of the item, null for all */
    public List<PlacedItem> list(String worldId, String item, Integer epoch) {
        return positionService.getAllItems(baseWorld(worldId), epochOf(epoch)).stream()
                .filter(position -> StringUtils.isBlank(item) || item.equals(position.getItemId()))
                .map(position -> toPlacedItem(position.getPublicData()))
                .toList();
    }

    /** A block hides an item at its place. */
    private void requireFree(WorldId world, BlockPosition position, boolean replace, Integer epoch) {
        blockService
                .find(world.getId(), ModelEditService.toVector(position), epoch)
                .ifPresent(place -> {
                    throw new IllegalArgumentException("Block "
                            + place.block().getBlock().getBlockTypeId() + " is at " + describe(position)
                            + ", an item needs a place without a block");
                });
        if (!replace) {
            positionService
                    .getItemAt(world, position.x(), position.y(), position.z(), epochOf(epoch))
                    .ifPresent(item -> {
                        throw new IllegalArgumentException("Item " + item.getItemId() + " lies at " + describe(position)
                                + ", a place holds one item");
                    });
        }
    }

    private void requireItemAt(WorldId world, BlockPosition position, Integer epoch) {
        if (positionService
                .getItemAt(world, position.x(), position.y(), position.z(), epochOf(epoch))
                .isEmpty()) {
            throw new IllegalArgumentException("No item at " + describe(position));
        }
    }

    private WItem requireItem(WorldId world, String name) {
        return itemService
                .findByItemId(world, name)
                .filter(WItem::isEnabled)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown item " + name + ", items belong to the region " + world.toRegionCollection()));
    }

    private static PlacedItem toPlacedItem(ItemBlockRef item) {
        return new PlacedItem(
                item.getName(),
                item.getTitle(),
                new BlockPosition(
                        (int) item.getPosition().getX(),
                        (int) item.getPosition().getY(),
                        (int) item.getPosition().getZ()));
    }

    private static WorldId baseWorld(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId();
    }

    private static int epochOf(Integer epoch) {
        return epoch == null ? 0 : epoch;
    }

    private static String describe(BlockPosition position) {
        return position.x() + "," + position.y() + "," + position.z();
    }
}
