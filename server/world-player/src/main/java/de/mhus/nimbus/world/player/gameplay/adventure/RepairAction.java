package de.mhus.nimbus.world.player.gameplay.adventure;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.GameplayAction;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.ItemValues;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

@Slf4j
public class RepairAction implements GameplayAction {

    /** Followed by the category to repair. No dots, they are not possible in the keys of server properties. */
    private static final String RESTORE_PREFIX = "restore_";

    private static final String RESTORE_ALL = RESTORE_PREFIX + "all";

    /** Scrolls are charged, not repaired */
    private static final String RESTORE_SCROLL = RESTORE_PREFIX + "scroll";

    private final AdventureGameplay adventure;

    public RepairAction(AdventureGameplay adventure) {
        this.adventure = adventure;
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
        if (shortcutKey != null) return false;
        return repair(session, serverInfo);
    }

    @Override
    public boolean handleEntityAction(
            PlayerSession session,
            WEntity entity,
            String userAction,
            String entityAction,
            String shortcutKey,
            JsonNode params) {
        if (shortcutKey != null) return false;
        if (entity == null || entity.getServer() == null) return false;
        return repair(session, entity.getServer());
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

    private boolean repair(PlayerSession session, Map<String, String> serverInfo) {
        if (!(session.getGameplayData() instanceof AdventureData data)) return false;

        String docId = data.getCachedCharacterDocId();
        if (docId == null) return false;

        // Check silver cost
        String costStr = serverInfo.get("cost");
        if (costStr != null && !costStr.isBlank()) {
            try {
                long cost = Long.parseLong(costStr.trim());
                if (cost > 0) {
                    boolean paid = adventure.getCharacterService().changeSilver(docId, -cost);
                    if (!paid) {
                        adventure
                                .getClientService()
                                .sendNotification(
                                        session, 3, "", "Not enough Silver", "n:textures/currencies/silver-coin.png");
                        return false;
                    }
                }
            } catch (NumberFormatException e) {
                log.warn("Invalid cost value: {}", costStr);
            }
        }

        boolean repaired = false;

        // Check for restore_all
        String restoreAllStr = serverInfo.get(RESTORE_ALL);
        if (restoreAllStr != null && !restoreAllStr.isBlank()) {
            double targetPercent = parsePercent(restoreAllStr);
            if (targetPercent > 0) {
                repair(session, data, null, targetPercent / 100.0);
                repaired = true;
            }
        }

        // Check for individual restore_<category> entries
        for (var entry : serverInfo.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith(RESTORE_PREFIX) || RESTORE_ALL.equals(key)) continue;

            String category = key.substring(RESTORE_PREFIX.length());
            double targetPercent = parsePercent(entry.getValue());
            if (targetPercent <= 0) continue;

            double targetValue = targetPercent / 100.0;
            repair(session, data, category, targetValue);
            repaired = true;
        }

        if (repaired) {
            adventure.getGameplayService().onBackpackModified(session);
            adventure
                    .getClientService()
                    .sendNotification(
                            session,
                            3,
                            "",
                            I18nUtil.builder()
                                    .en(isOnlyCharge(serverInfo) ? "Recharged" : "Repaired")
                                    .de(isOnlyCharge(serverInfo) ? "Aufgeladen" : "Repariert")
                                    .build(),
                            "n:textures/actions/repair.png");
            log.info("Player {} repaired items at block/entity", session.getEntityId());
        }

        return repaired;
    }

    private static boolean isOnlyCharge(Map<String, String> serverInfo) {
        return serverInfo.keySet().stream()
                .filter(key -> key.startsWith(RESTORE_PREFIX))
                .allMatch(RESTORE_SCROLL::equals);
    }

    /** @param category what is repaired (weapon, armor, tool ...), null for everything the player carries */
    private void repair(PlayerSession session, AdventureData data, String category, double condition) {
        data.getCachedItems().values().stream()
                .filter(item -> item.getCondition() != null)
                .filter(item -> category == null || category.equals(ItemValues.category(item)))
                .filter(item -> adventure.getInventoryHandler().hasItem(data, item.getName()))
                .forEach(item -> adventure
                        .getPlayerItemService()
                        .repair(session.getWorldId().getRegionId(), item.getName(), condition)
                        .ifPresent(newCondition ->
                                adventure.getCombatHandler().sendCondition(session, item.getName(), newCondition)));
    }

    private double parsePercent(String value) {
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            log.warn("Invalid restore percent value: {}", value);
            return 0;
        }
    }
}
