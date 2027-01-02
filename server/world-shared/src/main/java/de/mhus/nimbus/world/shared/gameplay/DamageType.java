package de.mhus.nimbus.world.shared.gameplay;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Classes of damage. An attack can have damage of each of them and there is a defense against each of them.
 *
 * <p>Physical and magical are also the two ways an attack can hit, they have an accuracy and an evasion. The others
 * are elements, they come along with an attack and have none of their own.</p>
 */
@Getter
@RequiredArgsConstructor
public enum DamageType {
    PHYSICAL("physical", false),
    MAGICAL("magical", false),
    HEAT("heat", true),
    COLD("cold", true),
    LIGHTNING("lightning", true);

    /** Name in stats and in properties, e.g. heat in heat.damage and combat_heat_damage */
    private final String id;

    private final boolean element;

    public String damageStat() {
        return id + ".damage";
    }

    public String defenseStat() {
        return id + ".defense";
    }

    public String accuracyStat() {
        return id + ".accuracy";
    }

    public String evasionStat() {
        return id + ".evasion";
    }
}
