package de.mhus.nimbus.world.control.service;

import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.region.InventoryService;
import de.mhus.nimbus.world.shared.world.WChestService;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Moves items between chests and backpacks. An item is always taken away first and given only if that was possible,
 * so several players at the same chest do not get the same item.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChestTransferService {

    private final WChestService chestService;
    private final InventoryService inventoryService;

    /** @return false if it was not possible, everything is where it was then */
    public boolean toBackpack(String chestId, String characterId, WorldId worldId, String itemId, int amount) {
        ItemRef taken = chestService.takeItem(chestId, itemId, amount).orElse(null);
        if (taken == null) return false;
        if (inventoryService.give(characterId, worldId, itemId, amount)) return true;
        putBack(chestId, taken);
        return false;
    }

    /** @return false if it was not possible, everything is where it was then */
    public boolean toChest(String characterId, String chestId, WorldId worldId, String itemId, int amount) {
        if (!inventoryService.take(characterId, itemId, amount)) return false;
        ItemRef item = ItemRef.builder().itemId(itemId).amount(amount).build();
        if (chestService.putItem(chestId, item)) return true;
        if (!inventoryService.give(characterId, worldId, itemId, amount)) {
            log.error("Item {} x{} of character {} got lost", itemId, amount, characterId);
        }
        return false;
    }

    /**
     * Take an item out of a chest as a step of a larger transfer.
     *
     * @param undo gets what puts it back
     */
    public Optional<ItemRef> take(String chestId, String itemId, int amount, UndoStack undo) {
        Optional<ItemRef> taken = chestService.takeItem(chestId, itemId, amount);
        taken.ifPresent(item -> undo.add(() -> putBack(chestId, item)));
        return taken;
    }

    /** Give an item that was taken before. It goes into the chest if the backpack does not accept it. */
    public void deliver(ItemRef item, String characterId, WorldId worldId, String fallbackChestId) {
        if (!inventoryService.give(characterId, worldId, item.getItemId(), item.getAmount())) {
            putBack(fallbackChestId, item);
        }
    }

    private void putBack(String chestId, ItemRef item) {
        if (!chestService.putItem(chestId, item)) {
            log.error("Item {} x{} of chest {} got lost", item.getItemId(), item.getAmount(), chestId);
        }
    }
}
