package de.mhus.nimbus.world.shared.gameplay;

import java.util.EnumMap;
import java.util.Map;

/**
 * What a defender has against an attack.
 *
 * @param defense         taken from the damage, by its type
 * @param physicalEvasion chance to evade a physical attack (0-1)
 * @param magicalEvasion  chance to evade a magical attack (0-1)
 */
public record CombatDefense(Map<DamageType, Double> defense, double physicalEvasion, double magicalEvasion) {

    /** Defense of an entity without skills */
    public static CombatDefense of(EntityCombatData data) {
        return of(data, 1, 1);
    }

    /**
     * @param physicalSkill factor of the physical defense
     * @param magicalSkill  factor of the magical defense and of the one against the elements
     */
    public static CombatDefense of(EntityCombatData data, double physicalSkill, double magicalSkill) {
        Map<DamageType, Double> defense = new EnumMap<>(DamageType.class);
        for (DamageType type : DamageType.values()) {
            double skill = type == DamageType.PHYSICAL ? physicalSkill : magicalSkill;
            defense.put(type, data.getEffective(type.defenseStat()) * skill);
        }
        return new CombatDefense(
                defense,
                data.getEffective(DamageType.PHYSICAL.evasionStat()) * physicalSkill,
                data.getEffective(DamageType.MAGICAL.evasionStat()) * magicalSkill);
    }

    public double against(DamageType type) {
        return defense.getOrDefault(type, 0.0);
    }
}
