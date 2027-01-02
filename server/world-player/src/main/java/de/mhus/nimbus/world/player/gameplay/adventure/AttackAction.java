package de.mhus.nimbus.world.player.gameplay.adventure;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.GameplayAction;
import de.mhus.nimbus.world.player.service.GameplayUtil;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.AdventureSkills;
import de.mhus.nimbus.world.shared.gameplay.CombatStat;
import de.mhus.nimbus.world.shared.gameplay.DamageType;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.gameplay.ItemValues;
import de.mhus.nimbus.world.shared.gameplay.VitalValue;
import de.mhus.nimbus.world.shared.gameplay.WeaponUtil;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * Attack action: publishes the attacker's combat stats via Redis.
 * The target (player or NPC) receives the ATTACK message and calculates
 * actual damage using their own defense values via CombatResolver.
 */
@Slf4j
public class AttackAction implements GameplayAction {

    private static final double STAMINA_COST = 5.0;
    private static final double ATTACK_ADRENALINE = 5.0;

    /** The position of the player on the server is a bit older than that of the client */
    private static final double RANGE_TOLERANCE = 3.0;

    /** In addition the client aims at the body, the big ones are wide */
    private static final double BODY_TOLERANCE = 3.0;

    private final AdventureGameplay basic;

    public AttackAction(AdventureGameplay basic) {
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
        // Blocks cannot be attacked, but an area weapon hits what is around them
        String weaponItemId = resolveWeaponItemId(session, shortcutKey, params);
        return performAttack(session, null, weaponItemId, params);
    }

    @Override
    public boolean handleEntityAction(
            PlayerSession session,
            WEntity entity,
            String userAction,
            String entityAction,
            String shortcutKey,
            JsonNode params) {
        if (entity == null) return false;
        String targetEntityId = entity.getName();
        if (targetEntityId == null) return false;

        String weaponItemId = resolveWeaponItemId(session, shortcutKey, params);
        return performAttack(session, targetEntityId, weaponItemId, params);
    }

    @Override
    public boolean handleItemAction(PlayerSession session, WItem item, String itemAction, JsonNode params) {
        // No self-attack, only an area weapon can be used without a target
        return item != null && performAttack(session, null, item.getName(), params);
    }

    @Override
    public boolean handlePlayerAction(
            PlayerSession session,
            String targetEntityId,
            String action,
            String shortcutKey,
            Long timestamp,
            JsonNode params) {
        if (targetEntityId == null) return false;
        String weaponItemId = resolveWeaponItemId(session, shortcutKey, params);
        return performAttack(session, targetEntityId, weaponItemId, params);
    }

    /**
     * @param targetEntityId Attacked entity or player, null if only a place was hit
     * @param weaponItemId   Weapon, null for bare hands
     */
    private boolean performAttack(PlayerSession session, String targetEntityId, String weaponItemId, JsonNode params) {
        if (!(session.getGameplayData() instanceof AdventureData data)) return false;

        String worldId = session.getWorldId() != null ? session.getWorldId().getId() : null;
        if (worldId == null) return false;

        boolean bareHands = weaponItemId == null || AdventureGameplay.FIST_ITEM_ID.equals(weaponItemId);
        if (!bareHands && !basic.getInventoryHandler().hasItem(data, weaponItemId)) {
            log.debug("Player {} does not have the weapon {}", session.getEntityId(), weaponItemId);
            return false;
        }
        WItem weaponItem = weaponItemId != null && data.getCachedItems() != null
                ? data.getCachedItems().get(weaponItemId)
                : null;
        if (Hands.needsHand(weaponItem) && !Hands.isHeld(data.getCachedBackpack(), weaponItemId)) {
            basic.getInventoryHandler().sendNotHeld(session);
            return false;
        }
        if (weaponItem != null && weaponItem.broken()) {
            if (data.isNoticeDue()) basic.getCombatHandler().notifyBroken(session, weaponItem);
            return false;
        }
        double areaRadius = WeaponUtil.getAreaRadius(weaponItem);
        Vector3 areaCenter = areaRadius > 0 ? resolveAreaCenter(session, weaponItem, params) : null;
        if (targetEntityId == null && areaCenter == null) return false;

        // Check gameMode (PvP/PvE)
        boolean playersAllowed = false;
        boolean entitiesAllowed = false;
        if (areaCenter != null) {
            String gameMode = basic.resolveGameMode(session);
            playersAllowed = gameMode.contains("P");
            entitiesAllowed = gameMode.contains("E");
        }
        if (areaCenter != null
                ? !playersAllowed && !entitiesAllowed
                : !basic.isAttackAllowed(session, targetEntityId)) {
            log.debug("Attack blocked by gameMode: {} -> {}", session.getEntityId(), targetEntityId);
            return false;
        }

        // Check stamina
        VitalValue stamina = data.getVital("stamina");
        if (stamina != null && stamina.getCurrent() < STAMINA_COST) {
            log.debug(
                    "Player {} has insufficient stamina for attack ({} < {})",
                    session.getEntityId(),
                    stamina.getCurrent(),
                    STAMINA_COST);
            if (data.isNoticeDue()) {
                basic.getClientService()
                        .sendNotification(
                                session,
                                0,
                                "",
                                I18nUtil.builder()
                                        .en("Not enough stamina")
                                        .de("Zu wenig Ausdauer")
                                        .build(),
                                null);
            }
            return false;
        }

        // Check attack speed cooldown
        // The weapon in use counts, no matter if it is worn
        Map<String, Double> weapon = bareHands ? Map.of() : ItemValues.effects(weaponItem);
        double attackSpeed = getEffective(data, weapon, "attackSpeed");
        if (attackSpeed <= 0) attackSpeed = 1.0;
        double cooldownMs = 1000.0 / attackSpeed;
        long now = System.currentTimeMillis();
        if (now < data.getNextAttackAllowed()) {
            log.trace(
                    "Player {} attack on cooldown ({}ms remaining)",
                    session.getEntityId(),
                    data.getNextAttackAllowed() - now);
            return false;
        }
        if (ItemValues.isUsedUp(weaponItem)
                && !bareHands
                && !basic.getCombatHandler().useUp(session, data, weaponItem)) return false;
        data.setNextAttackAllowed(now + (long) cooldownMs);

        // Deduct stamina
        if (stamina != null) {
            stamina.setCurrent(stamina.getCurrent() - STAMINA_COST);
            stamina.clamp();
        }

        // Read weapon properties (bare fists: melee + physical + weapon)
        String rangeType = getServerProp(weaponItem, "rangeType", "melee");
        String damageType = getServerProp(weaponItem, "damageType", "physical");
        String weaponType = getServerProp(weaponItem, "type", "weapon");

        // Skill factors based on weapon properties
        double rangeSkillFactor = calculateRangeSkillFactor(data, rangeType);
        double magicSkillFactor = AdventureSkills.COMBAT_MAGIC.getValue(data.getCachedSkills()) / 100.0;

        // Combat stats scaled by skill and damage type, the condition of the weapon is part of its damage. The elements
        // come along with the way the weapon hits.
        boolean hasMagical = damageType.contains(DamageType.MAGICAL.getId());
        boolean hasPhysical = !hasMagical || damageType.contains(DamageType.PHYSICAL.getId());
        double physicalFactor = hasPhysical ? rangeSkillFactor : 0;
        double magicalFactor = hasMagical ? magicSkillFactor : 0;

        Map<DamageType, Double> damages = new EnumMap<>(DamageType.class);
        for (DamageType type : DamageType.values()) {
            double factor =
                    switch (type) {
                        case PHYSICAL -> physicalFactor;
                        case MAGICAL -> magicalFactor;
                        case HEAT, COLD, LIGHTNING -> Math.max(physicalFactor, magicalFactor);
                    };
            damages.put(type, getEffective(data, weapon, type.damageStat()) * factor);
        }
        double physAcc = getEffective(data, weapon, DamageType.PHYSICAL.accuracyStat()) * physicalFactor;
        double magAcc = getEffective(data, weapon, DamageType.MAGICAL.accuracyStat()) * magicalFactor;
        double critChance = getEffective(data, weapon, "critChance");
        double critMult = getEffective(data, weapon, "critMultiplier");

        // Publish attack via Redis (include sessionId for position lookup and weaponItemId)
        VitalDeltaBroadcastMessage attack = VitalDeltaBroadcastMessage.builder()
                .attackId(UUID.randomUUID().toString())
                .worldId(worldId)
                .targetEntityId(targetEntityId)
                .sourceEntityId(session.getEntityId())
                .sourceSessionId(session.getSessionId())
                .center(areaCenter)
                .radius(areaRadius)
                .damages(damages)
                .physicalAccuracy(physAcc)
                .magicalAccuracy(magAcc)
                .critChance(critChance)
                .critMultiplier(critMult)
                .weaponItemId(weaponItemId)
                .dot(WeaponUtil.getDot(weaponItem))
                .build();
        if (areaCenter != null) {
            basic.getVitalDeltaPublisher()
                    .publishAreaAttack(attack, WeaponUtil.getAreaDelay(weaponItem), playersAllowed, entitiesAllowed);
        } else {
            attack.setSourcePosition(session.getLastPosition());
            attack.setReach(WeaponUtil.getRange(weaponItem) + RANGE_TOLERANCE + BODY_TOLERANCE);
            basic.getVitalDeltaPublisher().publishAttack(attack);
        }

        // Play attack sound (weapon-specific or default, random pick from comma-separated list)
        String attackSoundValue = getServerProp(weaponItem, "sound_attack", null);
        String attackSound = GameplayUtil.resolveSound(attackSoundValue, GameplayUtil.SOUND_ATTACK);
        basic.getClientService().sendCommand(session, "playSound", List.of(attackSound));

        // Adrenaline gain + combat timer reset
        basic.getEffectProcessor().addAdrenaline(data, ATTACK_ADRENALINE);
        basic.getEffectProcessor().onCombatAction(data);

        log.debug(
                "Player {} attacked {} with {} {} [range={}, dmgType={}, damage={}, accuracy={}/{}, crit={}/{}]",
                session.getEntityId(),
                targetEntityId,
                weaponType,
                weaponItemId,
                rangeType,
                damageType,
                damages,
                physAcc,
                magAcc,
                critChance,
                critMult);
        return true;
    }

    /**
     * The client tells where the weapon hits, the place has to be in the range of the weapon.
     *
     * @return null if there is no such place
     */
    private Vector3 resolveAreaCenter(PlayerSession session, WItem weapon, JsonNode params) {
        JsonNode target = params != null ? params.get("targetPosition") : null;
        Vector3 player = session.getLastPosition();
        if (target == null || !target.isObject() || player == null) return null;

        Vector3 center = Vector3.builder()
                .x(target.path("x").asDouble())
                .y(target.path("y").asDouble())
                .z(target.path("z").asDouble())
                .build();
        double maxDistance = WeaponUtil.getRange(weapon) + RANGE_TOLERANCE;
        if (!WeaponUtil.isInArea(center, maxDistance, player)) {
            log.debug("Area attack of {} is out of range: {}", session.getEntityId(), center);
            return null;
        }
        return center;
    }

    private String resolveWeaponItemId(PlayerSession session, String shortcutKey, JsonNode params) {
        // Try to resolve from shortcut (e.g. shortcut type "right_hand")
        if (shortcutKey != null) {
            String itemId = basic.resolveShortcutItemId(session, shortcutKey, params);
            if (itemId != null) return itemId;
        }
        // Otherwise the weapon in one of the active hands
        if (!(session.getGameplayData() instanceof AdventureData data) || data.getCachedItems() == null) return null;
        return Stream.of(Hands.LEFT, Hands.RIGHT)
                .map(type -> Hands.itemIn(
                        data.getCachedBackpack(),
                        type,
                        id -> data.getCachedItems().get(id)))
                .filter(itemId -> itemId != null
                        && ItemValues.isWeapon(data.getCachedItems().get(itemId)))
                .findFirst()
                .orElse(null);
    }

    private double calculateRangeSkillFactor(AdventureData data, String rangeType) {
        boolean melee = rangeType.contains("melee");
        boolean ranged = rangeType.contains("ranged");
        if (melee && ranged) {
            // Hybrid weapon: use the higher skill
            double meleeSkill = AdventureSkills.COMBAT_MELEE.getValue(data.getCachedSkills()) / 100.0;
            double rangedSkill = AdventureSkills.COMBAT_RANGED.getValue(data.getCachedSkills()) / 100.0;
            return Math.max(meleeSkill, rangedSkill);
        } else if (ranged) {
            return AdventureSkills.COMBAT_RANGED.getValue(data.getCachedSkills()) / 100.0;
        } else {
            return AdventureSkills.COMBAT_MELEE.getValue(data.getCachedSkills()) / 100.0;
        }
    }

    private String getServerProp(WItem item, String key, String defaultValue) {
        if (item == null || item.getServer() == null) return defaultValue;
        String val = item.getServer().get(key);
        return val != null && !val.isBlank() ? val.trim() : defaultValue;
    }

    /** Value of the player together with what the weapon adds to it */
    private double getEffective(AdventureData data, Map<String, Double> weapon, String statName) {
        CombatStat stat = data.getCombatStat(statName);
        if (stat == null) return 0;
        double percent = stat.getBuffPercent() + weapon.getOrDefault(statName + "Percent", 0.0);
        return Math.max(0, (stat.getBase() + stat.getBuffFlat() + weapon.getOrDefault(statName, 0.0)) * (1 + percent));
    }
}
