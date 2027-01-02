package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.world.WItem;
import org.apache.commons.lang3.math.NumberUtils;

/**
 * When an attack on an area strikes. A single strike is an area that does not last.
 *
 * @param delay    seconds the area is announced before the first strike, server property area_delay, 0 = no warning
 * @param duration seconds the area keeps striking, server property area_duration, 0 = one strike
 * @param interval seconds between two strikes, server property area_interval
 */
public record AreaTiming(double delay, double duration, double interval) {

    private static final double MAX_SECONDS = 30.0;
    private static final double DEFAULT_INTERVAL = 0.5;
    private static final double MIN_INTERVAL = 0.25;

    /** One strike without a warning */
    public static final AreaTiming AT_ONCE = new AreaTiming(0, 0, DEFAULT_INTERVAL);

    public static AreaTiming of(WItem weapon) {
        if (WeaponUtil.getAreaRadius(weapon) <= 0) return AT_ONCE;
        return new AreaTiming(
                property(weapon, "area_delay", 0, 0),
                property(weapon, "area_duration", 0, 0),
                property(weapon, "area_interval", DEFAULT_INTERVAL, MIN_INTERVAL));
    }

    private static double property(WItem weapon, String name, double defaultValue, double min) {
        return Math.clamp(NumberUtils.toDouble(weapon.getServer().get(name), defaultValue), min, MAX_SECONDS);
    }

    public int strikes() {
        return Math.max(1, (int) Math.round(duration / interval));
    }

    /** Whether one can leave the area before the strike, the first one is 0 */
    public boolean isAvoidable(int strike) {
        return delay > 0 || strike > 0;
    }

    /** Seconds from the attack until the area is harmless again */
    public double total() {
        return delay + duration;
    }
}
