package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stateless utility class for combat damage resolution.
 *
 * <ol>
 *   <li>Physical and magical damage each need a hit: random &lt; accuracy * (1 - evasion)
 *   <li>The elements (heat, cold, lightning) come along if one of them hits. An attack that has nothing but elements
 *       hits by the better of both ways.
 *   <li>Crit check: random &lt; critChance, multiplies the whole damage
 *   <li>Every type of damage is reduced by its own defense: max(0, damage - defense)
 *   <li>What is left is added up to one damage
 * </ol>
 */
public final class CombatResolver {

    private CombatResolver() {}

    /**
     * @param hit    whether the attack has hit, the defense may still have taken all of its damage
     * @param damage negative value = damage to health, 0 = missed or fully blocked
     */
    public record Result(boolean hit, double damage) {}

    /**
     * Resolve an attack message against a defender. Nobody evades an attack that is a sure hit,
     * the defense reduces its damage as usual.
     */
    public static Result resolve(VitalDeltaBroadcastMessage attack, CombatDefense defense) {
        boolean sure = attack.isSureHit();
        double physicalChance = sure ? 1 : attack.getPhysicalAccuracy() * (1 - defense.physicalEvasion());
        double magicalChance = sure ? 1 : attack.getMagicalAccuracy() * (1 - defense.magicalEvasion());

        boolean physical = attack.damageOf(DamageType.PHYSICAL) > 0;
        boolean magical = attack.damageOf(DamageType.MAGICAL) > 0;
        boolean physicalHit = physical && roll(physicalChance);
        boolean magicalHit = magical && roll(magicalChance);
        boolean elementsHit = physical || magical
                ? physicalHit || magicalHit
                : attack.hasElements() && roll(Math.max(physicalChance, magicalChance));
        if (!physicalHit && !magicalHit && !elementsHit) return new Result(false, 0);

        double critFactor = roll(attack.getCritChance()) ? attack.getCritMultiplier() : 1;
        double total = 0;
        for (DamageType type : DamageType.values()) {
            boolean hit =
                    switch (type) {
                        case PHYSICAL -> physicalHit;
                        case MAGICAL -> magicalHit;
                        case HEAT, COLD, LIGHTNING -> elementsHit;
                    };
            if (hit) total += Math.max(0, attack.damageOf(type) * critFactor - defense.against(type));
        }
        return new Result(true, total > 0 ? -total : 0);
    }

    private static boolean roll(double chance) {
        return ThreadLocalRandom.current().nextDouble() < chance;
    }
}
