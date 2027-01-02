package de.mhus.nimbus.world.player.gameplay.adventure;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.GameplayAction;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.ActiveEffect;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.gameplay.ItemValues;
import de.mhus.nimbus.world.shared.gameplay.VitalCost;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import tools.jackson.databind.JsonNode;

/**
 * Starts the effects of an item, a block or an entity. What happens is only a matter of the server parameters, it may be
 * a shield that is raised, a potion against poison or a spell that turns the player into a giant.
 *
 * <ul>
 *   <li>effects: what has a duration or is instant happens now, e.g. "physical.defense:3:10". An effect without a
 *       duration belongs to the one who wears the item and is not meant here.</li>
 *   <li>effect_key: effects with the same key replace each other, default is the item itself</li>
 *   <li>cost: vital values that every use takes, e.g. "adrenaline:100". Nothing happens if there is not enough.</li>
 *   <li>overlayModelId: entity model of the effect "shape", the player looks like it until the effect ends</li>
 *   <li>effect_target: "self" (default) or "target" for the entity or player that is aimed at</li>
 *   <li>texture, sound: icon and sound, the default icon is the one of the item</li>
 * </ul>
 *
 * <p>An item that can be worn has to be worn and stays. Of others one of the stack or a charge is gone.</p>
 */
public class EffectAction implements GameplayAction {

    private static final String TARGET_OTHER = "target";

    protected final AdventureGameplay basic;

    public EffectAction(AdventureGameplay basic) {
        this.basic = basic;
    }

    @Override
    public boolean usesBlock() {
        return false;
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
        if (shortcutKey != null) {
            return useItem(session, basic.resolveShortcutItemId(session, shortcutKey, params), null);
        }
        applyServerEffects(session, serverInfo);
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
        if (shortcutKey != null) {
            return useItem(
                    session,
                    basic.resolveShortcutItemId(session, shortcutKey, params),
                    entity != null ? entity.getName() : null);
        }
        if (entity == null || entity.getServer() == null) return false;
        applyServerEffects(session, entity.getServer());
        return true;
    }

    @Override
    public boolean handleItemAction(PlayerSession session, WItem item, String itemAction, JsonNode params) {
        return useItem(session, item.getName(), null);
    }

    @Override
    public boolean handlePlayerAction(
            PlayerSession session,
            String targetEntityId,
            String action,
            String shortcutKey,
            Long timestamp,
            JsonNode params) {
        return useItem(session, basic.resolveShortcutItemId(session, shortcutKey, params), targetEntityId);
    }

    /** @param targetEntityId who is aimed at, null if there is nobody */
    private boolean useItem(PlayerSession session, String itemId, String targetEntityId) {
        if (itemId == null
                || !(session.getGameplayData() instanceof AdventureData data)
                || data.getCachedItems() == null) return false;
        WItem item = data.getCachedItems().get(itemId);
        if (!ItemValues.hasUseEffect(item) || !basic.getInventoryHandler().hasItem(data, itemId)) return false;

        // A potion can still be drunk, but no shield can be raised
        if (Hands.isWearable(item) && basic.getCombatHandler().isKeptFromFighting(session, data)) return false;
        if (Hands.isWearable(item) && !Hands.isInUse(data.getCachedBackpack(), itemId)) {
            basic.getInventoryHandler().sendNotHeld(session);
            return false;
        }
        if (item.broken()) {
            if (data.isNoticeDue()) basic.getCombatHandler().notifyBroken(session, item);
            return false;
        }
        Map<String, String> server = item.getServer();
        List<ActiveEffect> effects = withModel(ItemValues.useEffects(item), server);
        String key = StringUtils.defaultIfBlank(server.get("effect_key"), "item:" + item.templateName());
        if (targetEntityId != null && TARGET_OTHER.equals(server.get("effect_target"))) {
            effects = effects.stream().filter(effect -> !effect.isInstant()).toList();
            effects.forEach(effect -> effect.setTargetEntityId(targetEntityId));
            key += "@" + targetEntityId;
        }
        if (effects.isEmpty()) return false;
        List<VitalCost> costs = ItemValues.costs(item);
        if (!basic.getCombatHandler().canPay(session, data, costs)) return false;
        if (ItemValues.isUsedUp(item) && !basic.getCombatHandler().useUp(session, data, item)) return false;
        data.pay(costs);

        var itemData = item.getPublicData();
        start(
                session,
                data,
                key,
                effects,
                server,
                itemData != null ? itemData.getTexture() : null,
                itemData != null ? itemData.getTitle() : null);
        return true;
    }

    /** Effects of a block or an entity on the player who interacts with it. */
    private void applyServerEffects(PlayerSession session, Map<String, String> server) {
        if (!(session.getGameplayData() instanceof AdventureData data)) return;
        String definitions = server.get("effects");
        String key = StringUtils.defaultIfBlank(server.get("effect_key"), "place:" + definitions);
        List<ActiveEffect> effects = ActiveEffect.parseAll(definitions, key).stream()
                .filter(ActiveEffect::isUsable)
                .toList();
        List<VitalCost> costs = VitalCost.parseAll(server.get(ItemValues.PROPERTY_COST));
        if (effects.isEmpty() || !basic.getCombatHandler().canPay(session, data, costs)) return;
        data.pay(costs);
        start(session, data, key, withModel(effects, server), server, server.get("icon"), server.get("title"));
    }

    /** The definition of an effect has only numbers, the model for another shape is a property of its own. */
    private static List<ActiveEffect> withModel(List<ActiveEffect> effects, Map<String, String> server) {
        String modelId = StringUtils.trimToNull(server.get("overlayModelId"));
        effects.stream()
                .filter(effect -> ActiveEffect.STAT_SHAPE.equals(effect.getStat()))
                .forEach(effect -> effect.setModelId(modelId));
        return effects;
    }

    private void start(
            PlayerSession session,
            AdventureData data,
            String key,
            List<ActiveEffect> effects,
            Map<String, String> server,
            String defaultTexture,
            String title) {
        String texture = StringUtils.firstNonBlank(server.get("texture"), defaultTexture);
        basic.getEffectHandler().start(session, data, key, effects, texture, title);
        String sound = server.get("sound");
        if (StringUtils.isNotBlank(sound)) {
            basic.getClientService().sendCommand(session, "playSound", List.of(sound));
        }
    }
}
