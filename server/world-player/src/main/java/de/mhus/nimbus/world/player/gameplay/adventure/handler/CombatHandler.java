package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.service.GameplayUtil;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.ActiveEffect;
import de.mhus.nimbus.world.shared.gameplay.AdventureSkills;
import de.mhus.nimbus.world.shared.gameplay.CombatDefense;
import de.mhus.nimbus.world.shared.gameplay.CombatResolver;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.gameplay.ItemValues;
import de.mhus.nimbus.world.shared.gameplay.Paralysis;
import de.mhus.nimbus.world.shared.gameplay.Skill;
import de.mhus.nimbus.world.shared.gameplay.VitalCost;
import de.mhus.nimbus.world.shared.gameplay.VitalValue;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.Strings;

/**
 * Handles combat mechanics: incoming attacks, player death, armor wear,
 * damage type matching, and health status broadcasting.
 */
@Slf4j
public class CombatHandler {

    public static final Set<WEARABLE_SLOT> BODY_ARMOR_SLOTS = Set.of(
            WEARABLE_SLOT.HEAD,
            WEARABLE_SLOT.BODY,
            WEARABLE_SLOT.LEGS,
            WEARABLE_SLOT.FEET,
            WEARABLE_SLOT.NECK,
            WEARABLE_SLOT.ARMS,
            WEARABLE_SLOT.LEFT_RING,
            WEARABLE_SLOT.RIGHT_RING);

    /** Adrenaline for every attack of the player that hits */
    public static final double HIT_ADRENALINE = 5;

    /** Adrenaline for every attack that hits the player */
    private static final double DAMAGE_ADRENALINE = 3;

    private static final double DEFAULT_ARMOR_WEAR = 0.005;
    private static final double DEFAULT_WEAPON_WEAR = 0.01;

    /** A scroll is empty after one use */
    private static final double FULL_CHARGE = 1;

    private static final String TEXTURE_POISON = "n:textures/actions/poison.png";
    private static final String TEXTURE_WEAKENED = "n:textures/actions/weakened.png";
    private static final Map<String, String> TEXTURES_PARALYSIS = Map.of(
            Paralysis.MOVE.getStat(), "n:textures/actions/paralyze_move.png",
            Paralysis.FIGHT.getStat(), "n:textures/actions/paralyze_fight.png");

    private static final Map<String, String> VITALS_DE = Map.of(
            "health", "Leben",
            "stamina", "Ausdauer",
            "mana", "Mana",
            "adrenaline", "Adrenalin",
            "air", "Luft");

    private final AdventureGameplay gameplay;

    public CombatHandler(AdventureGameplay gameplay) {
        this.gameplay = gameplay;
    }

    /**
     * Handle an incoming ATTACK broadcast on the defender side.
     * Uses cached defence values (base + PassiveStats) to resolve damage via CombatResolver.
     * Checks gameMode on the defender's hex grid before applying damage.
     *
     * @param session The defender's session
     * @param data    The defender's AdventureData
     * @param msg     The incoming attack message
     */
    public void handleIncomingAttack(PlayerSession session, AdventureData data, VitalDeltaBroadcastMessage msg) {
        log.debug(
                "Incoming attack on player {} from {} [damage={}, accuracy={}/{}]",
                msg.getTargetEntityId(),
                msg.getSourceEntityId(),
                msg.getDamages(),
                msg.getPhysicalAccuracy(),
                msg.getMagicalAccuracy());
        // Nobody fights with the dead
        if (data.getDeathTimestamp() > 0) return;

        // Check gameMode on defender side
        if (!isAttackAllowed(session, msg.getSourceEntityId())) {
            log.debug(
                    "Incoming attack blocked by gameMode: {} -> {} (gameMode={})",
                    msg.getSourceEntityId(),
                    msg.getTargetEntityId(),
                    gameplay.resolveGameMode(session));
            return;
        }

        // Read defender's cached defence stats, scaled by defense skills. They depend on the condition of the armor.
        double physDefSkill = AdventureSkills.COMBAT_DEFENSE.getValue(data.getCachedSkills()) / 100.0;
        double magDefSkill = AdventureSkills.COMBAT_MAGIC_DEFENSE.getValue(data.getCachedSkills()) / 100.0;
        var defense = CombatDefense.of(data, physDefSkill, magDefSkill);

        // Resolve damage
        var result = CombatResolver.resolve(msg, defense);
        double damage = result.damage();

        // A player learns whether the attack has hit, NPCs do not care
        if (Strings.CS.startsWith(msg.getSourceEntityId(), "@")) {
            gameplay.getVitalDeltaPublisher().publishAttackResult(msg, damage);
        }

        if (damage == 0) {
            log.debug(
                    "Attack from {} on {} missed or was blocked by {}",
                    msg.getSourceEntityId(),
                    msg.getTargetEntityId(),
                    defense);
            if (!data.isFirst(msg.getAttackId(), "blocked")) return;
            // Sound: attack blocked
            gameplay.getClientService()
                    .sendCommand(
                            session,
                            "playSound",
                            List.of(GameplayUtil.resolveSound(null, GameplayUtil.SOUND_ATTACK_BLOCKED)));
            // Successful active defense: +1 skill experience
            if (data.getCachedCharacterDocId() != null) {
                gameplay.getCharacterService().addSkillExperience(data.getCachedCharacterDocId(), 1);
            }
            // What has taken the whole damage wears out too
            if (result.hit()) wearArmor(session, data, msg);
            return;
        }

        // Adrenaline gain + combat timer reset for defender
        gainAdrenaline(data, msg.getAttackId(), DAMAGE_ADRENALINE);
        gameplay.getEffectProcessor().onCombatAction(data);

        gameplay.getVitalsHandler().applyDamage(session, data, damage);

        // Sound: attack hit
        gameplay.getClientService()
                .sendCommand(
                        session, "playSound", List.of(GameplayUtil.resolveSound(null, GameplayUtil.SOUND_ATTACK_HIT)));

        addDot(session, data, msg);
        addHitEffects(session, data, msg);
        wearArmor(session, data, msg);
    }

    /**
     * Handle player death: check for 1up item first, otherwise enter death state.
     * In death state the server sends a "died" command to the client, waits 120 seconds,
     * then deletes the player session (no save) and closes the connection.
     */
    public void onPlayerDeath(PlayerSession session, AdventureData data) {
        if (data.getDeathTimestamp() > 0) {
            return; // Already dead
        }

        // Check backpack for a 1up item
        var oneUpItems = gameplay.getGameplayService().findItemsByEffect(session, "1up");
        String oneUpItemId = oneUpItems.isEmpty() ? null : oneUpItems.getFirst().getName();
        if (oneUpItemId != null) {
            // Consume the 1up item
            gameplay.getGameplayService().reduceItem(session, oneUpItemId, 1);

            // Reset all vitals to their default values (full revive)
            gameplay.getVitalsHandler().resetVitalsToDefaults(data);

            gameplay.getEffectHandler().endAll(session, data);

            data.setMovementState("WALK");

            gameplay.getClientService().sendSystemNotification(session, "1Up", "You have been revived!");
            log.info("Player {} used 1Up item {} to revive", session.getEntityId(), oneUpItemId);
            gameplay.getVitalsHandler().sendVitalsUpdate(session, data);
            return;
        }

        // Enter death state
        data.setDeathTimestamp(System.currentTimeMillis());

        // Send "died" command to client — client enters dead mode (fog, no movement, death pose)
        gameplay.getClientService().sendCommand(session, "died", List.of());

        log.info("Player {} entered death state in session {}", session.getEntityId(), session.getSessionId());
    }

    /**
     * Check if an attack is allowed based on the attacker's current hex grid gameMode.
     *
     * @param session       The attacker's session
     * @param targetEntityId The target entity ID (@ prefix = player -> PvP, else -> PvE)
     * @return true if the attack is allowed
     */
    public boolean isAttackAllowed(PlayerSession session, String targetEntityId) {
        String gameMode = gameplay.resolveGameMode(session);
        boolean targetIsPlayer = targetEntityId != null && targetEntityId.startsWith("@");
        return targetIsPlayer ? gameMode.contains("P") : gameMode.contains("E");
    }

    /**
     * Everything that protects against the damage wears out on its own: what is worn and what has been used to get an
     * effect, e.g. a raised shield.
     */
    private void wearArmor(PlayerSession session, AdventureData data, VitalDeltaBroadcastMessage msg) {
        var items = data.getCachedItems();
        if (items == null || !data.isFirst(msg.getAttackId(), "armor")) return;

        boolean worn = false;
        for (String itemId : findProtectingItemIds(data)) {
            WItem item = items.get(itemId);
            // the charge of what is not worn was taken when it was used
            if (ItemValues.isUsedUp(item) || !protectsAgainst(item, msg)) continue;
            worn |= wear(session, data, item, DEFAULT_ARMOR_WEAR, AdventureSkills.COMBAT_ARMOR_CARE);
            if (item != null && item.broken()) gameplay.getEffectHandler().endEffectsOf(session, data, item);
        }
        if (worn) gameplay.getStatsHandler().recalculatePassiveStats(data);
    }

    private Set<String> findProtectingItemIds(AdventureData data) {
        Set<String> itemIds = new LinkedHashSet<>();
        var backpack = data.getCachedBackpack();
        if (backpack != null && backpack.getWearingItemIds() != null) {
            backpack.getWearingItemIds().forEach((slot, itemId) -> {
                if (itemId != null
                        && Hands.isInUse(backpack, slot)
                        && (BODY_ARMOR_SLOTS.contains(slot)
                                || protectsInHand(data.getCachedItems().get(itemId)))) {
                    itemIds.add(itemId);
                }
            });
        }
        for (ActiveEffect effect : data.getActiveEffects()) {
            String itemId = ItemValues.itemIdOf(effect);
            if (itemId != null && ItemValues.isDefenseStat(effect.getStat())) itemIds.add(itemId);
        }
        return itemIds;
    }

    /** A weapon wears out by its own attacks only */
    private static boolean protectsInHand(WItem item) {
        return !ItemValues.isWeapon(item)
                && ItemValues.effects(item).keySet().stream().anyMatch(ItemValues::isDefenseStat);
    }

    private void addDot(PlayerSession session, AdventureData data, VitalDeltaBroadcastMessage msg) {
        ActiveEffect dot = data.addDot(msg.getDot(), msg.getWeaponItemId());
        if (dot == null) return;
        gameplay.getEffectHandler().show(session, dot.getKey(), TEXTURE_POISON, "", dot.getMaxDuration());
    }

    private void addHitEffects(PlayerSession session, AdventureData data, VitalDeltaBroadcastMessage msg) {
        for (ActiveEffect effect : data.addHitEffects(msg.getHitEffects(), msg.getWeaponItemId())) {
            String texture = TEXTURES_PARALYSIS.getOrDefault(effect.getStat(), TEXTURE_WEAKENED);
            gameplay.getEffectHandler().show(session, effect.getKey(), texture, "", effect.getMaxDuration());
        }
        gameplay.getEffectHandler().syncParalysis(session, data);
    }

    /** Whether the player is paralyzed and cannot fight, then the player is told so. */
    public boolean isKeptFromFighting(PlayerSession session, AdventureData data) {
        if (!data.isParalyzed(Paralysis.FIGHT)) return false;
        if (data.isNoticeDue()) {
            gameplay.getClientService()
                    .sendNotification(
                            session,
                            0,
                            "",
                            I18nUtil.builder()
                                    .en("You are paralyzed")
                                    .de("Du bist gelähmt")
                                    .build(),
                            null);
        }
        return true;
    }

    /** An attack has hit, the own one or that of somebody else. It counts once, no matter how often it strikes. */
    public void gainAdrenaline(AdventureData data, String attackId, double amount) {
        if (data.isFirst(attackId, "adrenaline")) gameplay.getEffectProcessor().addAdrenaline(data, amount);
    }

    /** Whether the player has enough of everything that it costs, otherwise the player is told what is missing. */
    public boolean canPay(PlayerSession session, AdventureData data, List<VitalCost> costs) {
        String missing = data.findUnpayable(costs);
        if (missing == null) return true;
        notifyNotEnough(session, data, missing);
        return false;
    }

    /** @param vital type of the vital value, e.g. stamina */
    public void notifyNotEnough(PlayerSession session, AdventureData data, String vital) {
        if (!data.isNoticeDue()) return;
        gameplay.getClientService()
                .sendNotification(
                        session,
                        0,
                        "",
                        I18nUtil.builder()
                                .en("Not enough " + vital)
                                .de("Zu wenig " + VITALS_DE.getOrDefault(vital, vital))
                                .build(),
                        null);
    }

    /**
     * Use an item that is not held, whether it hits or not: one of a stack is gone, a unique one loses a charge. A
     * unique one with wear=0 is never empty, e.g. a spell that only costs mana.
     *
     * @return false if there is nothing left to use
     */
    public boolean useUp(PlayerSession session, AdventureData data, WItem item) {
        if (item.getCondition() == null) {
            return gameplay.getGameplayService().reduceItem(session, item.getName(), 1);
        }
        if (item.broken()) return false;
        double charge = getItemWear(item, FULL_CHARGE);
        return charge <= 0 || wear(session, item, charge);
    }

    /** The attack with this weapon has hit. It wears out once, no matter how many targets were hit and how often. */
    public void wearWeapon(PlayerSession session, AdventureData data, String itemId, String attackId) {
        if (itemId == null || data.getCachedItems() == null) return;
        if (!data.isFirst(attackId, "weapon")) return;
        WItem item = data.getCachedItems().get(itemId);
        if (ItemValues.isUsedUp(item)) return; // the charge was taken when it was used
        wear(session, data, item, DEFAULT_WEAPON_WEAR, AdventureSkills.COMBAT_WEAPON_CARE);
    }

    /**
     * Wear out a unique item, skill 100 = normal wear, skill 200 = half of it.
     *
     * @return false if it is no unique item or already broken
     */
    private boolean wear(PlayerSession session, AdventureData data, WItem item, double defaultWear, Skill careSkill) {
        if (item == null || item.getCondition() == null || item.broken()) return false;
        double skillFactor = Math.max(0.01, careSkill.getValue(data.getCachedSkills()) / 100.0);
        return wear(session, item, getItemWear(item, defaultWear) / skillFactor);
    }

    private boolean wear(PlayerSession session, WItem item, double delta) {
        var condition =
                gameplay.getPlayerItemService().wear(session.getWorldId().getRegionId(), item.getName(), delta);
        if (condition.isEmpty()) return false;
        item.setCondition(condition.get());
        sendCondition(session, item.getName(), item.getCondition());
        if (item.broken()) notifyBroken(session, item);
        return true;
    }

    /** The client shows the condition of the items in the shortcut bar. */
    public void sendCondition(PlayerSession session, String itemId, double condition) {
        gameplay.getClientService().sendCommand(session, "itemCondition", List.of(itemId, String.valueOf(condition)));
    }

    public void notifyBroken(PlayerSession session, WItem item) {
        var itemData = item.getPublicData();
        String title = itemData != null && itemData.getTitle() != null ? itemData.getTitle() : item.templateName();
        boolean empty = ItemValues.isUsedUp(item);
        gameplay.getClientService()
                .sendNotification(
                        session,
                        0,
                        "",
                        I18nUtil.builder()
                                .en(title + (empty ? " is empty" : " is broken"))
                                .de(title + (empty ? " ist leer" : " ist kaputt"))
                                .build(),
                        itemData != null ? itemData.getTexture() : null);
    }

    private static boolean protectsAgainst(WItem item, VitalDeltaBroadcastMessage msg) {
        return ItemValues.protectedTypes(item).stream().anyMatch(type -> msg.damageOf(type) > 0);
    }

    /**
     * Get the wear value from an item's server properties.
     * Returns defaultWear if no "wear" property is set.
     */
    public double getItemWear(WItem item, double defaultWear) {
        if (item == null || item.getServer() == null) return defaultWear;
        String val = item.getServer().get("wear");
        if (val == null || val.isBlank()) return defaultWear;
        try {
            return Double.parseDouble(val.trim());
        } catch (NumberFormatException e) {
            return defaultWear;
        }
    }

    /**
     * Get a property from an item's server map.
     */
    public String getServerProp(WItem item, String key) {
        if (item == null || item.getServer() == null) return null;
        return item.getServer().get(key);
    }

    /**
     * Broadcast health status to other players via entity status update.
     */
    public void publishPlayerHealthStatus(PlayerSession session, AdventureData data) {
        VitalValue health = data.getVital("health");
        if (health == null) return;
        String worldId = session.getWorldId() != null ? session.getWorldId().getId() : null;
        String entityId = session.getEntityId();
        if (worldId == null || entityId == null) return;

        gameplay.getEntityStatusPublisher()
                .publishStatusUpdate(
                        worldId,
                        entityId,
                        Map.of("health", health.getCurrent(), "healthMax", health.getEffectiveMax()),
                        session.getWebSocketSession().getId());
    }
}
