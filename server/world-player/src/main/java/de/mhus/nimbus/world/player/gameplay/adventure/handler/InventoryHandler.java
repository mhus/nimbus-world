package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.PlayerInfo;
import de.mhus.nimbus.generated.types.ShortcutDefinition;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.BasicGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.AdventureSkills;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.region.ItemIds;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * Handles inventory management: caching backpack/wearing/shortcut items,
 * resolving shortcut item IDs and actions, sending item use feedback,
 * and creating synthetic fist/block items.
 */
@Slf4j
public class InventoryHandler {

    /** Time to switch the hands, no attack is possible meanwhile */
    private static final long HAND_SWITCH_MS = 500;

    private final AdventureGameplay gameplay;

    public InventoryHandler(AdventureGameplay gameplay) {
        this.gameplay = gameplay;
    }

    /**
     * Reload character data from DB and refresh inventory cache in AdventureData.
     * Loads all items referenced by backpack, wearings, and shortcuts.
     */
    public void refreshInventoryCache(PlayerSession session, AdventureData data) {
        try {
            String entityId = session.getEntityId();
            if (entityId == null || session.getWorldId() == null) return;

            PlayerId playerId = PlayerId.of(entityId).orElse(null);
            if (playerId == null) return;

            String regionId = session.getWorldId().getRegionId();
            var freshData = gameplay.getPlayerService().getPlayer(playerId, session.getClientType(), regionId);
            if (freshData.isEmpty()) return;

            // Update session with fresh player data
            session.setPlayer(freshData.get());

            var character = freshData.get().character();
            PlayerBackpack backpack = character.getBackpack();
            PlayerInfo playerInfo = character.getPublicData();

            // Cache raw data
            data.setCachedBackpack(backpack != null ? backpack : new PlayerBackpack());
            data.setCachedShortcuts(Hands.withDefaultShortcuts(playerInfo != null ? playerInfo.getShortcuts() : null));

            // Reuse already cached templates, they don't change during a session, but unique items do
            Map<String, WItem> items = new HashMap<>();
            if (data.getCachedItems() != null) {
                data.getCachedItems().forEach((itemId, item) -> {
                    if (!ItemIds.isInstance(itemId)) items.put(itemId, item);
                });
            }
            var worldId = session.getWorldId();

            // Backpack items
            if (backpack != null && backpack.getItemIds() != null) {
                for (String itemId : backpack.getItemIds().keySet()) {
                    if (!items.containsKey(itemId)) {
                        gameplay.getPlayerItemService()
                                .resolve(worldId, itemId)
                                .ifPresent(item -> items.put(itemId, item));
                    }
                }
            }

            // Wearing items
            if (backpack != null && backpack.getWearingItemIds() != null) {
                for (String itemId : backpack.getWearingItemIds().values()) {
                    if (itemId != null && !items.containsKey(itemId)) {
                        gameplay.getPlayerItemService()
                                .resolve(worldId, itemId)
                                .ifPresent(item -> items.put(itemId, item));
                    }
                }
            }

            // Shortcut-referenced items
            if (playerInfo != null && playerInfo.getShortcuts() != null) {
                for (ShortcutDefinition shortcut : playerInfo.getShortcuts().values()) {
                    if (shortcut != null && shortcut.getItemId() != null && !items.containsKey(shortcut.getItemId())) {
                        gameplay.getPlayerItemService()
                                .resolve(worldId, shortcut.getItemId())
                                .ifPresent(item -> items.put(shortcut.getItemId(), item));
                    }
                }
            }

            // Add synthetic fist/block items (always available)
            items.put(BasicGameplay.FIST_ITEM_ID, createSyntheticFistItem(data));
            items.put(BasicGameplay.BLOCK_ITEM_ID, createSyntheticBlockItem(data));

            data.setCachedItems(items);

            // Recalculate passive stats from wearings + skills
            gameplay.getStatsHandler().recalculatePassiveStats(data);

            log.debug(
                    "Refreshed inventory cache for player {}: backpack={}, wearings={}, shortcuts={}, items={}",
                    entityId,
                    backpack != null && backpack.getItemIds() != null
                            ? backpack.getItemIds().size()
                            : 0,
                    backpack != null && backpack.getWearingItemIds() != null
                            ? backpack.getWearingItemIds().size()
                            : 0,
                    data.getCachedShortcuts().size(),
                    items.size());
        } catch (Exception e) {
            log.error(
                    "Failed to refresh inventory cache for session {}: {}", session.getSessionId(), e.getMessage(), e);
        }
    }

    /**
     * Refresh inventory cache when backpack is modified.
     */
    public void onBackpackModified(PlayerSession session) {
        if (session.getGameplayData() instanceof AdventureData data) {
            refreshInventoryCache(session, data);
        }
    }

    /**
     * Refresh inventory cache when wearings are modified.
     */
    public void onWearingModified(PlayerSession session) {
        if (session.getGameplayData() instanceof AdventureData data) {
            refreshInventoryCache(session, data);
        }
    }

    /**
     * Refresh inventory cache when shortcuts are modified.
     */
    public void onShortcutModified(PlayerSession session) {
        if (session.getGameplayData() instanceof AdventureData data) {
            refreshInventoryCache(session, data);
        }
    }

    /** Use the other pair of hands. Takes a moment in which the player cannot attack. */
    public void switchHands(PlayerSession session, AdventureData data) {
        long now = System.currentTimeMillis();
        if (now < data.getNextHandSwitchAllowed() || data.getCachedCharacterDocId() == null) return;
        data.setNextHandSwitchAllowed(now + HAND_SWITCH_MS);

        int pair = Hands.otherPair(Hands.activePair(data.getCachedBackpack()));
        if (!gameplay.getCharacterService().setActiveHandPair(data.getCachedCharacterDocId(), pair)) {
            log.warn("Cannot switch the hands of {}, the character does not exist", session.getEntityId());
            return;
        }
        data.setNextAttackAllowed(Math.max(data.getNextAttackAllowed(), now + HAND_SWITCH_MS));
        refreshInventoryCache(session, data);
        gameplay.getClientService().sendCommand(session, "ShortcutModified", List.of());
        notifyHands(session, data, pair);
    }

    /** The bar with the hands may be hidden, so the player is told what they hold now */
    private void notifyHands(PlayerSession session, AdventureData data, int pair) {
        List<WItem> held = Stream.of(Hands.LEFT, Hands.RIGHT)
                .map(type -> Hands.itemIn(
                        data.getCachedBackpack(),
                        type,
                        id -> data.getCachedItems().get(id)))
                .filter(Objects::nonNull)
                .distinct()
                .map(id -> data.getCachedItems().get(id))
                .filter(item -> item != null && item.getPublicData() != null)
                .toList();
        String titles = held.stream()
                .map(item -> StringUtils.defaultIfBlank(item.getPublicData().getTitle(), item.templateName()))
                .collect(Collectors.joining(" + "));
        gameplay.getClientService()
                .sendNotification(
                        session,
                        3,
                        "",
                        I18nUtil.builder()
                                .en("Hands " + pair + ": " + (held.isEmpty() ? "empty" : titles))
                                .de("Hände " + pair + ": " + (held.isEmpty() ? "leer" : titles))
                                .build(),
                        held.isEmpty()
                                ? "n:textures/hands/fist.png"
                                : held.getFirst().getPublicData().getTexture());
    }

    /**
     * Resolve the itemId from a shortcut key using cached data.
     * Handles shortcut types: 'use' -> shortcutDef.itemId, hand types -> item in the
     * active hand or the fist.
     * Returns null for 'interact', 'none', 'cmd' or if no item is found.
     */
    public String resolveShortcutItemId(PlayerSession session, String shortcutKey) {
        if (!(session.getGameplayData() instanceof AdventureData data)) return null;
        if (shortcutKey == null) return null;

        var shortcuts = data.getCachedShortcuts();
        if (shortcuts == null) return null;

        var shortcutDef = shortcuts.get(shortcutKey);
        if (shortcutDef == null) return null;

        String type = shortcutDef.getType();
        if (type == null) return null;

        return switch (type) {
            case "use" -> shortcutDef.getItemId();
            case Hands.LEFT, Hands.RIGHT -> {
                String itemId = Hands.itemIn(
                        data.getCachedBackpack(),
                        type,
                        id -> data.getCachedItems() != null
                                ? data.getCachedItems().get(id)
                                : null);
                yield itemId != null ? itemId : BasicGameplay.FIST_ITEM_ID;
            }
            case "fist" -> BasicGameplay.FIST_ITEM_ID;
            case "block" -> BasicGameplay.BLOCK_ITEM_ID;
            case "interact" -> BasicGameplay.SHORTCUT_INTERACT_ACTION;
            default -> null; // 'none', 'cmd' -> no item
        };
    }

    /**
     * Resolve the item's action from the shortcut key using cached data.
     * Falls back to loading from DB if item is not in cache.
     */
    public String resolveShortcutItemAction(PlayerSession session, String shortcutKey) {
        if (!(session.getGameplayData() instanceof AdventureData data)) {
            return null;
        }

        String itemId = resolveShortcutItemId(session, shortcutKey);
        if (itemId == null) return null;
        if (BasicGameplay.SHORTCUT_INTERACT_ACTION.equals(itemId)) {
            return BasicGameplay.SHORTCUT_INTERACT_ACTION;
        }

        var cachedItems = data.getCachedItems();
        if (cachedItems != null) {
            WItem item = cachedItems.get(itemId);
            if (item != null && item.getServer() != null) {
                return item.getServer().get("action");
            }
        }

        // Fallback: item not in cache, load from DB
        WItem item = gameplay.getPlayerItemService()
                .resolve(session.getWorldId(), itemId)
                .orElse(null);
        if (item == null || item.getServer() == null) return null;
        return item.getServer().get("action");
    }

    /**
     * Send visual feedback to the client after a successful item use.
     */
    public void sendItemUseFeedback(PlayerSession session, String shortcutKey) {
        if (shortcutKey == null) return;
        if (!(session.getGameplayData() instanceof AdventureData data)) return;

        String itemId = resolveShortcutItemId(session, shortcutKey);
        if (itemId == null) return;

        var cachedItems = data.getCachedItems();
        WItem item = cachedItems != null ? cachedItems.get(itemId) : null;
        if (item == null) {
            item = gameplay.getPlayerItemService()
                    .resolve(session.getWorldId(), itemId)
                    .orElse(null);
        }
        if (item == null || item.getPublicData() == null) return;

        String texture = item.getPublicData().getTexture();
        if (texture == null || texture.isBlank()) return;

        gameplay.getClientService().sendCommand(session, "flashImage", List.of(texture, "500", "0.5"));
    }

    /**
     * Create synthetic fist item with attack stats derived from character skills.
     * Base physical damage from combat.melee skill level.
     */
    public WItem createSyntheticFistItem(AdventureData data) {
        var skills = data.getCachedSkills();
        int melee = skills != null ? AdventureSkills.COMBAT_MELEE.getValue(skills) : 0;
        double physDmg = 2.0 + melee * 0.1;
        double physAcc = 0.6 + melee * 0.005;

        return WItem.builder()
                .name(BasicGameplay.FIST_ITEM_ID)
                .publicData(Item.builder()
                        .name(BasicGameplay.FIST_ITEM_ID)
                        .title("Fist")
                        .texture("n:textures/hands/fist.png")
                        .build())
                .server(Map.of(
                        "action", "attack", "effects", "physical.damage:" + physDmg + ",physical.accuracy:" + physAcc))
                .build();
    }

    /**
     * Create synthetic block item with defense stats derived from character skills.
     * Base physical defense from combat.defense skill level.
     */
    public WItem createSyntheticBlockItem(AdventureData data) {
        var skills = data.getCachedSkills();
        int defense = skills != null ? AdventureSkills.COMBAT_DEFENSE.getValue(skills) : 0;
        double physDef = 1.0 + defense * 0.1;
        double physEvasion = 0.1 + defense * 0.005;

        return WItem.builder()
                .name(BasicGameplay.BLOCK_ITEM_ID)
                .publicData(Item.builder()
                        .name(BasicGameplay.BLOCK_ITEM_ID)
                        .title("Block")
                        .texture("n:textures/hands/block.png")
                        .build())
                .server(Map.of(
                        "action",
                        "block",
                        "effects",
                        "physical.defense:" + physDef + ",physical.evasion:" + physEvasion))
                .build();
    }

    /** Whether the player carries the item, a shortcut may still know one that is gone. */
    public boolean hasItem(AdventureData data, String itemId) {
        var backpack = data.getCachedBackpack();
        if (backpack == null) return false;
        return backpack.getItemIds() != null && backpack.getItemIds().getOrDefault(itemId, 0) > 0
                || backpack.getWearingItemIds() != null
                        && backpack.getWearingItemIds().containsValue(itemId);
    }
}
