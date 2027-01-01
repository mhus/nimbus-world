package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.redis.ItemBlockUpdatePublisher;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Puts items into the world and takes them away, players see it at once. Items lie one by one: a place holds a single
 * item, but the same item may lie at many places.
 */
@Service
@RequiredArgsConstructor
public class ItemPlacementService {

    private static final int MAX_STACK = 16;

    private final WItemPositionService positionService;
    private final ItemBlockUpdatePublisher publisher;
    private final RItemService playerItemService;

    /**
     * Put an item at a free place.
     *
     * @throws IllegalStateException if another item lies there
     */
    public WItemPosition place(WorldId worldId, WItem item, Vector3Int position, int epoch) {
        if (positionService
                .getItemAt(worldId, position.getX(), position.getY(), position.getZ(), epoch)
                .isPresent()) {
            throw new IllegalStateException(
                    "Another item lies at " + TypeUtil.toStringWorldCoord(position) + ", a place holds one item");
        }
        return put(worldId, toRef(item, position), epoch);
    }

    /** Put an item at its position, it replaces the item that lies there. */
    public WItemPosition put(WorldId worldId, ItemBlockRef item, int epoch) {
        boolean unique = RItemService.isUnique(
                playerItemService.resolve(worldId, item.getName()).orElse(null));
        // only stacks show how many they are
        if (item.getAmount() <= 1) item.setAmount(unique ? 0 : 1);
        WItemPosition placed = positionService.put(worldId, item, epoch);
        publisher.publishItemAdded(worldId, placed.getPublicData(), epoch);
        return placed;
    }

    /** Put an item back into the world, above the position if other items lie there. */
    public WItemPosition putOnTop(WorldId worldId, ItemBlockRef item, int epoch) {
        Vector3Int position = WItemPosition.blockPosition(item.getPosition());
        int y = IntStream.range(position.getY(), position.getY() + MAX_STACK)
                .filter(height -> positionService
                        .getItemAt(worldId, position.getX(), height, position.getZ(), epoch)
                        .isEmpty())
                .findFirst()
                .orElseThrow(() ->
                        new IllegalStateException("Too many items lie at " + TypeUtil.toStringWorldCoord(position)));
        position.setY(y);
        item.setPosition(toVector(position));
        return put(worldId, item, epoch);
    }

    /**
     * Take the item away that lies at a position.
     *
     * @return the item, empty if there is none
     */
    public Optional<ItemBlockRef> remove(WorldId worldId, Vector3Int position, int epoch) {
        Optional<ItemBlockRef> removed =
                positionService.remove(worldId, position, epoch).map(WItemPosition::getPublicData);
        removed.ifPresent(item -> publisher.publishItemRemoved(worldId, item.getName(), position, epoch));
        return removed;
    }

    /** Take the item away from the closest of the places where it lies. */
    public Optional<ItemBlockRef> removeNearest(WorldId worldId, String itemId, Vector3 position, int epoch) {
        return positionService.getAllItems(worldId, epoch).stream()
                .filter(item -> itemId.equals(item.getItemId()))
                .map(WItemPosition::getPublicData)
                .min(Comparator.comparingDouble(
                        item -> position == null ? 0 : squaredDistance(item.getPosition(), position)))
                .flatMap(item -> remove(worldId, WItemPosition.blockPosition(item.getPosition()), epoch));
    }

    private static ItemBlockRef toRef(WItem item, Vector3Int position) {
        Item data = item.getPublicData();
        if (data == null) {
            throw new IllegalArgumentException("Item " + item.getName() + " has no data");
        }
        return ItemBlockRef.builder()
                .name(item.getName())
                .position(toVector(position))
                .texture(data.getTexture())
                .scaleX(data.getScaleX())
                .scaleY(data.getScaleY())
                .offset(data.getOffset())
                .title(data.getTitle())
                .build();
    }

    private static Vector3 toVector(Vector3Int position) {
        return Vector3.builder()
                .x(position.getX())
                .y(position.getY())
                .z(position.getZ())
                .build();
    }

    private static double squaredDistance(Vector3 a, Vector3 b) {
        double x = a.getX() - b.getX();
        double y = a.getY() - b.getY();
        double z = a.getZ() - b.getZ();
        return x * x + y * y + z * z;
    }
}
