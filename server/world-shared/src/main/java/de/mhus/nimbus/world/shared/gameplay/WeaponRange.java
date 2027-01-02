package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.apache.commons.lang3.math.NumberUtils;

/**
 * Distances in blocks at which a weapon works. They are public parameters of the item, the client aims with them too.
 *
 * @param min     a target that is nearer can not be hit, parameter rangeMin
 * @param max     a target that is farther away can not be hit, parameter range
 * @param falloff share of the hit chance that is lost on the way from min to max (0-1), parameter rangeFalloff. Always 0
 *                for a weapon that hits an area, there the distance to the center counts.
 */
public record WeaponRange(double min, double max, double falloff) {

    /** Reach of a hand, also of items that tell nothing else. The client uses the same value. */
    public static final double DEFAULT_MAX = 5.0;

    /** Reach of a fist. The client uses the same value. */
    public static final WeaponRange FIST = new WeaponRange(0, 3, 0);

    /**
     * The client aims at the body and knows newer positions than the server, a target may be a bit off. The check of
     * the client is the exact one.
     */
    private static final double TOLERANCE = 3.0;

    private static final double TOLERANCE_MIN = 1.5;

    /** @param weapon null = fist */
    public static WeaponRange of(WItem weapon) {
        if (weapon == null || CombatConstants.FIST_ITEM_ID.equals(weapon.getName())) return FIST;
        Map<String, String> parameters =
                weapon.getPublicData() == null ? null : weapon.getPublicData().getParameters();
        double max = parameter(parameters, "range");
        if (max <= 0) max = DEFAULT_MAX;
        return new WeaponRange(
                Math.clamp(parameter(parameters, "rangeMin"), 0, max),
                max,
                WeaponUtil.getAreaRadius(weapon) > 0 ? 0 : Math.clamp(parameter(parameters, "rangeFalloff"), 0, 1));
    }

    private static double parameter(Map<String, String> parameters, String name) {
        return parameters == null ? 0 : NumberUtils.toDouble(parameters.get(name), 0);
    }

    /** Whether a target at the distance can be hit, with some tolerance */
    public boolean allows(double distance) {
        return distance <= max + TOLERANCE && distance >= min - TOLERANCE_MIN;
    }

    /** Factor of the hit chance at a distance, 1 = nothing is lost */
    public double accuracyAt(double distance) {
        if (falloff <= 0 || max <= min) return 1;
        return 1 - falloff * Math.clamp((distance - min) / (max - min), 0, 1);
    }
}
