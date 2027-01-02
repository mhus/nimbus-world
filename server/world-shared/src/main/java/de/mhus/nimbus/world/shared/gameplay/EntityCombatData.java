package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.region.ItemIds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;

/**
 * Shared combat data container for any entity (players and NPCs).
 * Holds vital values, combat stats, and active effects.
 *
 * <p>Players extend this via AdventureData with additional adventure-specific fields.
 * NPCs use this directly, initialized from WEntity.server properties.</p>
 */
@Data
public class EntityCombatData extends GameplayData {

    private static final String VITAL_HEALTH = "health";
    private static final String SOURCE_DOT = "dot:";
    private static final String SOURCE_HIT = "hit:";

    /** Time to run away or to strike back before the next paralysis */
    private static final double PARALYSIS_PAUSE_SECONDS = 5;

    private static final String STAT_RESISTANCE = "resistance.";
    private static final String PROPERTY_COMBAT = "combat_";
    private static final String PROPERTY_RESISTANCE = PROPERTY_COMBAT + "resistance_";

    /** All vital values keyed by type (health, stamina, mana, etc.) */
    private Map<String, VitalValue> vitals = new LinkedHashMap<>();

    /** All combat stats keyed by type (physical.damage, physical.defense, etc.) */
    private Map<String, CombatStat> combatStats = new LinkedHashMap<>();

    /** Active effects (buffs, debuffs, DoTs), changed by the tick, by attacks and by what the player does */
    private List<ActiveEffect> activeEffects = new CopyOnWriteArrayList<>();

    /** Until when a paralysis cannot start again, by its stat (millis, transient) */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private final transient Map<String, Long> paralysisProtection = new HashMap<>();

    /** Timestamp of last tick for delta calculation */
    private long lastTickTimestamp;

    /** Passive stats from equipment + skills, recalculated on inventory/skill change (transient) */
    private transient PassiveStats passiveStats;

    /** Combat strategy when attacked (FLEE, ATTACK_FLEE, ATTACK_REPEAT) */
    private CombatStrategy combatStrategy = CombatStrategy.FLEE;

    /** Weapon item ID used for attacks (default: fist) */
    private String weaponItemId = CombatConstants.FIST_ITEM_ID;

    /**
     * Get a vital value by type, or null if not found.
     */
    public VitalValue getVital(String type) {
        return vitals.get(type);
    }

    /** Current value of a vital, 0 if there is none */
    public double getVitalCurrent(String type) {
        VitalValue vital = vitals.get(type);
        return vital == null ? 0 : vital.getCurrent();
    }

    /**
     * Get a combat stat by type, or null if not found.
     */
    public CombatStat getCombatStat(String type) {
        return combatStats.get(type);
    }

    /** Value of a combat stat with all buffs, 0 if there is none */
    public double getEffective(String type) {
        CombatStat stat = combatStats.get(type);
        return stat == null ? 0 : stat.getEffective();
    }

    /**
     * Start effects that take the place of those with the same key, so the same thing never counts twice: a shield that
     * is raised again starts anew, another one replaces it with its own values. They count at once, not only from the
     * next tick on.
     *
     * @param key     what the effects belong to, e.g. shield
     * @param effects new effects, nothing to only end the former ones
     */
    public synchronized void renewEffects(String key, List<ActiveEffect> effects) {
        List<ActiveEffect> former =
                activeEffects.stream().filter(e -> key.equals(e.getKey())).toList();
        activeEffects.removeIf(e -> key.equals(e.getKey()));
        former.forEach(effect -> addToCombatStat(effect, -1));
        for (ActiveEffect effect : effects) {
            effect.setKey(key);
            if (effect.isInstant()) {
                applyInstantEffect(effect);
            } else {
                activeEffects.add(effect);
                addToCombatStat(effect, 1);
            }
        }
        combatStats.values().forEach(CombatStat::recalculate);
    }

    private void addToCombatStat(ActiveEffect effect, int sign) {
        if (!effect.isRemote()) {
            addToCombatStat(effect.getStat(), sign * effect.getValue() * effect.getStacks());
        }
    }

    /** Add a buff to a combat stat, e.g. physical.defense or physical.defensePercent. Others are ignored. */
    public void addToCombatStat(String statName, double value) {
        if (statName == null) return;
        CombatStat stat = combatStats.get(statName);
        if (stat != null) {
            stat.setBuffFlat(stat.getBuffFlat() + value);
            return;
        }
        CombatStat percentOf = combatStats.get(Strings.CS.removeEnd(statName, "Percent"));
        if (percentOf != null) percentOf.setBuffPercent(percentOf.getBuffPercent() + value);
    }

    /**
     * How much of the damage over time of a type is taken away: by nature, by what is worn and by effects.
     *
     * @param type e.g. poison
     * @return 0 = nothing, 1 = immune
     */
    public double getResistance(String type) {
        String statName = STAT_RESISTANCE + type;
        CombatStat nature = combatStats.get(statName);
        double resistance = nature == null ? 0 : nature.getBase();
        if (passiveStats != null) resistance += passiveStats.getStat(statName);
        for (ActiveEffect effect : activeEffects) {
            if (statName.equals(effect.getStat()) && !effect.isRemote()) {
                resistance += effect.getValue() * effect.getStacks();
            }
        }
        return Math.clamp(resistance, 0, 1);
    }

    /** All resistances that the entity has, by the type of the damage over time, e.g. poison */
    public Map<String, Double> getResistances() {
        Stream<String> passive = passiveStats == null ? Stream.empty() : passiveStats.getStats().keySet().stream();
        Map<String, Double> resistances = new TreeMap<>();
        Stream.of(combatStats.keySet().stream(), passive, activeEffects.stream().map(ActiveEffect::getStat))
                .flatMap(Function.identity())
                .filter(stat -> Strings.CS.startsWith(stat, STAT_RESISTANCE))
                .map(stat -> stat.substring(STAT_RESISTANCE.length()))
                .distinct()
                .forEach(type -> resistances.put(type, getResistance(type)));
        resistances.values().removeIf(value -> value == 0);
        return resistances;
    }

    /**
     * Add damage over time. The same source again starts it anew instead of adding to it.
     *
     * @param definition see {@link ActiveEffect#parseDot}, nothing happens if it is blank
     * @param weaponId   what has caused it, e.g. poison
     * @return the new effect, null if there is none or the entity is immune to it
     */
    public ActiveEffect addDot(String definition, String weaponId) {
        if (definition == null || definition.isBlank()) return null;
        ActiveEffect dot = ActiveEffect.parseDot(definition, SOURCE_DOT + ItemIds.templateOf(weaponId));
        if (getResistance(dot.getModifierType()) >= 1) return null;
        renewEffects(dot.getSource(), List.of(dot));
        return dot;
    }

    /**
     * Start what the hit of a weapon does besides its damage. The probability of each effect is rolled once.
     *
     * <p>Nobody is paralyzed all the time: another hit does not prolong it, and after it is over it cannot start again
     * for a moment.</p>
     *
     * @param definitions see {@link ActiveEffect#parseAll}, only effects with a duration, may be null
     * @param weaponId    what has caused it
     * @return the effects that have started
     */
    public synchronized List<ActiveEffect> addHitEffects(String definitions, String weaponId) {
        String source = SOURCE_HIT + ItemIds.templateOf(weaponId);
        List<ActiveEffect> started = new ArrayList<>();
        for (ActiveEffect effect : ActiveEffect.parseAll(definitions, source)) {
            if (effect.isPermanent() || effect.isInstant()) continue;
            if (ThreadLocalRandom.current().nextDouble() >= effect.getProbability()) continue;
            effect.setProbability(1);
            String key = source + "/" + effect.getStat();
            if (Paralysis.isParalysis(effect.getStat())) {
                key = effect.getStat();
                if (!startParalysis(effect)) continue;
            }
            renewEffects(key, List.of(effect));
            started.add(effect);
        }
        return started;
    }

    /** @return false if the entity is protected against it */
    private boolean startParalysis(ActiveEffect effect) {
        long now = System.currentTimeMillis();
        if (now < paralysisProtection.getOrDefault(effect.getStat(), 0L)) return false;
        double seconds = effect.getMaxDuration() * (1 - getResistance(Paralysis.RESISTANCE));
        if (seconds <= 0) return false;
        effect.setDuration(seconds);
        effect.setMaxDuration(seconds);
        paralysisProtection.put(effect.getStat(), now + Math.round((seconds + PARALYSIS_PAUSE_SECONDS) * 1000));
        return true;
    }

    /** Whether the entity cannot do this at the moment */
    public boolean isParalyzed(Paralysis paralysis) {
        return activeEffects.stream()
                .anyMatch(effect ->
                        paralysis.getStat().equals(effect.getStat()) && !effect.isRemote() && !effect.isExpired());
    }

    /** Entity model that is shown instead of the own one, the latest counts. Null if there is none. */
    public String getShapeModelId() {
        return activeEffects.stream()
                .filter(effect -> ActiveEffect.STAT_SHAPE.equals(effect.getStat())
                        && StringUtils.isNotBlank(effect.getModelId())
                        && !effect.isRemote()
                        && !effect.isExpired())
                .map(ActiveEffect::getModelId)
                .reduce((former, latest) -> latest)
                .orElse(null);
    }

    /**
     * Find what is missing to pay the costs. Nobody can pay with the last bit of health.
     *
     * @return type of the first vital value there is not enough of, null if everything can be paid
     */
    public String findUnpayable(List<VitalCost> costs) {
        for (VitalCost cost : costs) {
            double current = getVitalCurrent(cost.vital());
            if (current < cost.amount() || VITAL_HEALTH.equals(cost.vital()) && current == cost.amount()) {
                return cost.vital();
            }
        }
        return null;
    }

    /** Take the costs, see {@link #findUnpayable} */
    public void pay(List<VitalCost> costs) {
        for (VitalCost cost : costs) {
            VitalValue vital = vitals.get(cost.vital());
            if (vital == null) continue;
            vital.setCurrent(vital.getCurrent() - cost.amount());
            vital.clamp();
        }
    }

    /**
     * Apply an instant effect (e.g., "health.current:50" = heal 50 HP immediately).
     */
    private void applyInstantEffect(ActiveEffect effect) {
        String vitalType = effect.getStatGroup();
        VitalValue vital = vitals.get(vitalType);
        if (vital != null) {
            vital.setCurrent(vital.getCurrent() + effect.getValue() * effect.getStacks());
            vital.clamp();
        }
    }

    /**
     * Initialize with base combat defaults: health, stamina, mana + all combat stats.
     * Suitable for NPCs that only need the basic combat vitals (no hunger/thirst/adrenaline/air).
     */
    public void initBaseDefaults() {
        vitals.put("health", VitalValue.of("health", 100, 0.5, "#FF4444", "Health", 0));
        vitals.put("stamina", VitalValue.of("stamina", 100, 2.0, "#44CC44", "Stamina", 1));
        vitals.put("mana", VitalValue.of("mana", 100, 1.0, "#AA44FF", "Mana", 2));

        for (DamageType type : DamageType.values()) {
            initCombatStat(type.damageStat(), type == DamageType.PHYSICAL ? 5 : 0);
            initCombatStat(type.defenseStat(), 0);
        }
        initCombatStat(DamageType.PHYSICAL.accuracyStat(), 0.7);
        initCombatStat(DamageType.PHYSICAL.evasionStat(), 0.1);
        initCombatStat(DamageType.MAGICAL.accuracyStat(), 0.7);
        initCombatStat(DamageType.MAGICAL.evasionStat(), 0.05);
        initCombatStat("attackSpeed", 1.0);
        initCombatStat("critChance", 0.05);
        initCombatStat("critMultiplier", 1.5);

        lastTickTimestamp = System.currentTimeMillis();
    }

    private void initCombatStat(String type, double base) {
        combatStats.put(type, CombatStat.of(type, base));
    }

    /**
     * Create EntityCombatData from WEntity.server properties.
     * Properties format (underscores instead of dots for MongoDB compatibility):
     * <ul>
     *   <li>vital_health=100, vital_health_regen=0.5</li>
     *   <li>vital_mana=50, vital_stamina=80</li>
     *   <li>combat_physical_damage=10, combat_physical_accuracy=0.7</li>
     *   <li>combat_heat_damage=4, combat_heat_defense=20 (any {@link DamageType})</li>
     *   <li>combat_attackSpeed=1.2, combat_critChance=0.05</li>
     *   <li>combat_resistance_poison=1 (any type of damage over time, 1 = immune)</li>
     *   <li>combat_range=c (c=close, f=far, cf=both)</li>
     * </ul>
     *
     * @param server WEntity.server properties map
     * @return Initialized EntityCombatData, or null if no combat properties found
     */
    public static EntityCombatData fromEntityProperties(Map<String, String> server) {
        if (server == null) return null;

        boolean hasCombatProps =
                server.keySet().stream().anyMatch(k -> k.startsWith("vital_") || k.startsWith("combat_"));
        if (!hasCombatProps) return null;

        EntityCombatData data = new EntityCombatData();
        data.initBaseDefaults();

        // Override vitals from properties (underscore format: vital_health, vital_health_regen)
        overrideVital(data, server, "health", "#FF4444", "Health", 0);
        overrideVital(data, server, "stamina", "#44CC44", "Stamina", 1);
        overrideVital(data, server, "mana", "#AA44FF", "Mana", 2);

        // Every combat stat can be a property, with underscores instead of dots: combat_physical_damage
        data.getCombatStats().replaceAll((type, stat) -> {
            String value = server.get(PROPERTY_COMBAT + type.replace('.', '_'));
            return value == null ? stat : CombatStat.of(type, parseDouble(value, 0));
        });
        server.forEach((property, value) -> {
            if (property.startsWith(PROPERTY_RESISTANCE)) {
                String stat = STAT_RESISTANCE + property.substring(PROPERTY_RESISTANCE.length());
                data.getCombatStats().put(stat, CombatStat.of(stat, parseDouble(value, 0)));
            }
        });

        data.setLastTickTimestamp(System.currentTimeMillis());

        // Parse combat strategy (default: FLEE)
        String strategyVal = server.get("combat_strategy");
        data.setCombatStrategy(CombatStrategy.fromString(strategyVal));

        // Weapon item ID (default: fist)
        String weaponId = server.get("combat_weapon");
        if (weaponId != null && !weaponId.isBlank()) {
            data.setWeaponItemId(weaponId.trim());
        }

        return data;
    }

    /**
     * Apply weapon effects to this entity's combat stats.
     * Parses the weapon's "effects" string (same format as item effects:
     * "physical.damage:10,physical.accuracy:0.8") and adds the values
     * to the corresponding base combat stats.
     *
     * @param effectsDef Comma-separated effect definitions from WItem.server.effects
     */
    public void applyWeaponEffects(String effectsDef) {
        if (effectsDef == null || effectsDef.isBlank()) return;
        for (String effectStr : effectsDef.split(",")) {
            String trimmed = effectStr.trim();
            if (trimmed.isEmpty()) continue;
            String[] parts = trimmed.split(":");
            if (parts.length < 2) continue;
            String statName = parts[0].trim();
            double value;
            try {
                value = Double.parseDouble(parts[1].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            CombatStat stat = combatStats.get(statName);
            if (stat != null) {
                stat.setBase(stat.getBase() + value);
                stat.resetBuffs();
                stat.recalculate();
            } else {
                CombatStat newStat = CombatStat.of(statName, value);
                combatStats.put(statName, newStat);
            }
        }
    }

    private static void overrideVital(
            EntityCombatData data,
            Map<String, String> server,
            String vitalName,
            String color,
            String displayName,
            int order) {
        String baseKey = "vital_" + vitalName;
        String baseVal = server.get(baseKey);
        if (baseVal != null) {
            double base = parseDouble(baseVal, 100);
            double regen = parseDouble(server.get(baseKey + "_regen"), 0);
            VitalValue vital = VitalValue.of(vitalName, base, regen, color, displayName, order);
            data.getVitals().put(vitalName, vital);
        } else {
            // Check if regen is overridden even without base
            String regenVal = server.get(baseKey + "_regen");
            if (regenVal != null) {
                VitalValue vital = data.getVital(vitalName);
                if (vital != null) {
                    vital.setBaseRegenRate(parseDouble(regenVal, vital.getBaseRegenRate()));
                    vital.resetBuffs();
                    vital.recalculate();
                }
            }
        }
    }

    private static double parseDouble(String value, double defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
