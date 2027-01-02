package de.mhus.nimbus.world.player.gameplay.adventure;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.GameplayAction;
import de.mhus.nimbus.world.player.service.GameplayUtil;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.DropLocation;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;
import tools.jackson.databind.JsonNode;

/**
 * Action: drop.item
 *
 * Drops an item from the player's shortcut/backpack onto a block position.
 *
 * ServerInfo parameters:
 * - location: top/bottom/left/right/front/back (default: top) - relative placement to the block
 * - category: if set, only items with matching 'category' in their parameters can be dropped here
 * - logic: {item} is the name of the item, fired again with an empty name when the item is taken away
 * - sound: sound to play at block position (default: n:audio/actions/item_drop.ogg)
 */
@Slf4j
public class DropItemAction implements GameplayAction {

    public static final String NAME = "drop.item";

    /** Placeholder in "logic": name of the item that lies here now, empty after it was taken away */
    private static final String LOGIC_ITEM = "item";

    private final AdventureGameplay adventure;

    public DropItemAction(AdventureGameplay adventure) {
        this.adventure = adventure;
    }

    @Override
    public boolean firesLogic() {
        return true;
    }

    /** Tell the block about it that an item was taken away, if its logic uses the item. */
    public void onItemTaken(PlayerSession session, int x, int y, int z) {
        for (DropLocation location : DropLocation.values()) {
            Vector3Int block = location.blockOf(x, y, z);
            adventure
                    .getChunkService()
                    .getServerInfo(session.getWorldId(), block.getX(), block.getY(), block.getZ(), session.getEpoch())
                    .filter(serverInfo -> NAME.equals(serverInfo.get("action")))
                    .filter(serverInfo ->
                            DropLocation.of(serverInfo.get("location")).orElse(DropLocation.TOP) == location)
                    .filter(serverInfo -> Strings.CS.contains(serverInfo.get("logic"), "{" + LOGIC_ITEM + "}"))
                    .ifPresent(serverInfo -> adventure.fireLogicEffect(session, serverInfo, Map.of(LOGIC_ITEM, "")));
        }
    }

    @Override
    public boolean handleBlockAction(
            PlayerSession session,
            int x,
            int y,
            int z,
            String blockId,
            String groupId,
            String blockAction,
            JsonNode params,
            String userAction,
            String shortcutKey,
            Map<String, String> serverInfo) {
        if (shortcutKey == null) {
            log.debug("drop.item requires a shortcut key");
            return false;
        }

        // Resolve item behind shortcut (backpack mode passes itemId in params)
        String itemId = adventure.resolveShortcutItemId(session, shortcutKey, params);
        if (itemId == null) {
            log.debug("No item resolved for shortcut {}", shortcutKey);
            adventure.getClientService().sendNotification(session, 0, "", "No item selected", null);
            return false;
        }

        // Load WItem from DB for category check and display data
        var wItemOpt = adventure.getPlayerItemService().resolve(session.getWorldId(), itemId);
        if (wItemOpt.isEmpty()) {
            log.warn("Item {} not found in DB", itemId);
            adventure.getClientService().sendNotification(session, 0, "", "Item not found", null);
            return false;
        }
        WItem wItem = wItemOpt.get();

        // Category check
        String requiredCategory = serverInfo != null ? serverInfo.get("category") : null;
        if (requiredCategory != null && !requiredCategory.isBlank()) {
            String itemCategory = null;
            if (wItem.getPublicData() != null && wItem.getPublicData().getParameters() != null) {
                itemCategory = wItem.getPublicData().getParameters().get("category");
            }
            if (itemCategory == null || !requiredCategory.equals(itemCategory)) {
                log.debug("Item {} category '{}' does not match required '{}'", itemId, itemCategory, requiredCategory);
                adventure.getClientService().sendNotification(session, 0, "", "Wrong item type", null);
                return false;
            }
        }

        // Calculate target position based on location
        String parameter = serverInfo != null ? serverInfo.get("location") : null;
        DropLocation location = DropLocation.of(parameter).orElseGet(() -> {
            log.warn("Unknown location '{}', defaulting to top", parameter);
            return DropLocation.TOP;
        });
        Vector3Int target = location.itemAt(x, y, z);

        // Check if target position is free (no existing item)
        var existingItem = adventure
                .getItemPositionService()
                .getItemAt(session.getWorldId(), target.getX(), target.getY(), target.getZ(), session.getEpoch());
        if (existingItem.isPresent()) {
            log.debug(
                    "Position ({},{},{}) already occupied by item {}",
                    target.getX(),
                    target.getY(),
                    target.getZ(),
                    existingItem.get().getItemId());
            adventure.getClientService().sendNotification(session, 0, "", "Position occupied", null);
            return false;
        }

        // Remove item from backpack (also cleans up shortcuts if quantity reaches 0)
        boolean reduced = adventure.getGameplayService().takeItem(session, itemId);
        if (!reduced) {
            log.debug("Could not reduce item {} from backpack", itemId);
            adventure.getClientService().sendNotification(session, 0, "", "Item not available", null);
            return false;
        }

        // Place item in world for all clients
        try {
            adventure.getItemPlacementService().place(session.getWorldId(), wItem, target, session.getEpoch());
        } catch (RuntimeException e) {
            log.warn("Could not drop item {} of player {}", itemId, session.getEntityId(), e);
            adventure.getGameplayService().giveBackItem(session, itemId);
            adventure.getClientService().sendNotification(session, 0, "", "Position occupied", null);
            return false;
        }

        // Play sound at block position
        String soundValue = serverInfo != null ? serverInfo.get("sound") : null;
        String sound = GameplayUtil.resolveSound(soundValue, GameplayUtil.SOUND_ITEM_DROP);
        adventure
                .getClientService()
                .sendCommand(
                        session,
                        "playSoundAtPosition",
                        List.of(sound, String.valueOf(x), String.valueOf(y), String.valueOf(z)));

        var itemData = wItem.getPublicData();
        String title = itemData != null && itemData.getTitle() != null ? itemData.getTitle() : itemId;
        String texture = itemData != null ? itemData.getTexture() : null;
        adventure.getClientService().sendNotification(session, 3, "", "Dropped " + title, texture);
        log.info(
                "Player {} dropped item {} at ({},{},{})",
                session.getEntityId(),
                itemId,
                target.getX(),
                target.getY(),
                target.getZ());

        adventure.fireLogicEffect(session, serverInfo, Map.of(LOGIC_ITEM, wItem.templateName()));
        return true;
    }

    @Override
    public boolean handleEntityAction(
            PlayerSession session,
            WEntity entity,
            String userAction,
            String entityAction,
            String shortcutKey,
            JsonNode params) {
        return false;
    }

    @Override
    public boolean handleItemAction(PlayerSession session, WItem item, String itemAction, JsonNode params) {
        return false;
    }

    @Override
    public boolean handlePlayerAction(
            PlayerSession session,
            String targetEntityId,
            String action,
            String shortcutKey,
            Long timestamp,
            JsonNode params) {
        return false;
    }
}
