package de.mhus.nimbus.world.player.gameplay;

import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import tools.jackson.databind.JsonNode;

public interface GameplayAction {

    /**
     * @return true if the action fires the parameter "logic" of a block itself, because its result is part of it,
     *         e.g. the new status. Otherwise it is fired after the action.
     */
    default boolean firesLogic() {
        return false;
    }

    /**
     * @return false if the action only happens at a block and does nothing to it, like throwing a flask at a door.
     *         Then neither the condition nor the logic of the block counts when an item is used on it.
     */
    default boolean usesBlock() {
        return true;
    }

    boolean handleBlockAction(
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
            Map<String, String> serverInfo);

    boolean handleEntityAction(
            PlayerSession session,
            WEntity entity,
            String userAction,
            String entityAction,
            String shortcutKey,
            JsonNode params);

    boolean handleItemAction(PlayerSession session, WItem item, String itemAction, JsonNode params);

    boolean handlePlayerAction(
            PlayerSession session,
            String targetEntityId,
            String action,
            String shortcutKey,
            Long timestamp,
            JsonNode params);
}
