package de.mhus.nimbus.world.shared.gameplay;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.Data;

/**
 * Passive stats derived from worn equipment and skills.
 * Recalculated whenever inventory or skills change, NOT every tick.
 * These values are applied as permanent buffs during tick processing.
 *
 * <p>All values are final computed totals (equipment + skill contributions combined).
 * They are added to the buff accumulators in BaseEffectProcessor alongside active effects.</p>
 */
@Data
public class PassiveStats {

    // --- Vital buffs (additive) ---
    private double healthMax;
    private double healthRegen;
    private double staminaMax;
    private double staminaRegen;
    private double manaMax;
    private double manaRegen;

    // --- Vital buffs (percent) ---
    private double healthMaxPercent;
    private double staminaMaxPercent;
    private double manaMaxPercent;

    /** All other stats by name, e.g. physical.defense, heat.defensePercent or resistance.poison */
    private final Map<String, Double> stats = new ConcurrentHashMap<>();

    /** @return value of a stat that does not belong to a vital, 0 if there is none */
    public double getStat(String stat) {
        return stats.getOrDefault(stat, 0.0);
    }

    /**
     * Reset all passive stats to zero.
     */
    public void reset() {
        stats.clear();
        healthMax = 0;
        healthRegen = 0;
        staminaMax = 0;
        staminaRegen = 0;
        manaMax = 0;
        manaRegen = 0;
        healthMaxPercent = 0;
        staminaMaxPercent = 0;
        manaMaxPercent = 0;
    }

    /**
     * Add an effect definition to the passive stats.
     * Parses stat identifier and modifier type, adds value to the appropriate field.
     *
     * @param stat  Stat identifier, e.g. "physical.defense", "health.max", "health.maxPercent"
     * @param value Effect value (positive = buff, negative = debuff)
     */
    public void addEffect(String stat, double value) {
        if (stat == null || stat.isEmpty()) return;

        switch (stat) {
            // Vital flat
            case "health.max" -> healthMax += value;
            case "health.regen" -> healthRegen += value;
            case "stamina.max" -> staminaMax += value;
            case "stamina.regen" -> staminaRegen += value;
            case "mana.max" -> manaMax += value;
            case "mana.regen" -> manaRegen += value;
            // Vital percent
            case "health.maxPercent" -> healthMaxPercent += value;
            case "stamina.maxPercent" -> staminaMaxPercent += value;
            case "mana.maxPercent" -> manaMaxPercent += value;
            default -> stats.merge(stat, value, Double::sum);
        }
    }

    /**
     * Apply all passive stats as buffs to vitals and combat stats.
     * Called during tick processing after resetBuffs() and before active effects.
     */
    public void applyTo(EntityCombatData data) {
        // Vital buffs
        applyVitalBuff(data, "health", healthMax, healthMaxPercent, healthRegen);
        applyVitalBuff(data, "stamina", staminaMax, staminaMaxPercent, staminaRegen);
        applyVitalBuff(data, "mana", manaMax, manaMaxPercent, manaRegen);

        // Combat stat buffs, flat and percent
        stats.forEach(data::addToCombatStat);
    }

    private void applyVitalBuff(EntityCombatData data, String type, double flat, double percent, double regen) {
        VitalValue vital = data.getVital(type);
        if (vital == null) return;
        vital.setBuffFlat(vital.getBuffFlat() + flat);
        vital.setBuffPercent(vital.getBuffPercent() + percent);
        vital.setEffectiveRegenRate(vital.getEffectiveRegenRate() + regen);
    }
}
