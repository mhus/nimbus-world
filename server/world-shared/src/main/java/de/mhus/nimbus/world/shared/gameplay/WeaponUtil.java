package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

/**
 * Properties of weapons that are used by players and NPCs.
 */
@UtilityClass
@Slf4j
public class WeaponUtil {

    /** Reach of a hand in blocks, the client uses the same value */
    public static final double DEFAULT_RANGE = 5.0;

    private static final double MAX_AREA_RADIUS = 16.0;
    private static final double MAX_AREA_DELAY = 30.0;

    /** An area hits the whole body, not only the feet */
    private static final double BODY_HEIGHT = 1.8;

    /** Whether the weapon is made for a distance (server property rangeType) */
    public static boolean isRanged(WItem weapon) {
        return weapon != null
                && weapon.getServer() != null
                && StringUtils.contains(weapon.getServer().get("rangeType"), "ranged");
    }

    /** Range in blocks (public parameter range, the client aims with it) */
    public static double getRange(WItem weapon) {
        if (weapon == null || weapon.getPublicData() == null) return DEFAULT_RANGE;
        Map<String, String> parameters = weapon.getPublicData().getParameters();
        double range = parameters == null ? 0 : NumberUtils.toDouble(parameters.get("range"), 0);
        return range > 0 ? range : DEFAULT_RANGE;
    }

    /** Radius in blocks around the hit point in which everything is hit (server property area_radius), 0 = one target */
    public static double getAreaRadius(WItem weapon) {
        if (weapon == null || weapon.getServer() == null) return 0;
        return Math.clamp(NumberUtils.toDouble(weapon.getServer().get("area_radius"), 0), 0, MAX_AREA_RADIUS);
    }

    /**
     * Seconds between the warning on the ground and the strike (server property area_delay), 0 = at once.
     * Only who is still in the area then is hit.
     */
    public static double getAreaDelay(WItem weapon) {
        if (weapon == null || weapon.getServer() == null || getAreaRadius(weapon) <= 0) return 0;
        return Math.clamp(NumberUtils.toDouble(weapon.getServer().get("area_delay"), 0), 0, MAX_AREA_DELAY);
    }

    /**
     * Damage over time for everybody who is hit (server property dot), see {@link ActiveEffect#parseDot}.
     *
     * @return null if the weapon has none or if it is not valid
     */
    public static String getDot(WItem weapon) {
        String dot = weapon == null || weapon.getServer() == null
                ? null
                : weapon.getServer().get("dot");
        if (StringUtils.isBlank(dot)) return null;
        try {
            ActiveEffect.parseDot(dot, weapon.getName());
            return dot;
        } catch (IllegalArgumentException e) {
            log.warn("Invalid dot of item {}: {}", weapon.getName(), e.getMessage());
            return null;
        }
    }

    /**
     * Whether the target of an attack is near enough. This is checked where the target is simulated, only there its
     * position is known.
     *
     * @param target position, null if it is not known, then it can be hit
     */
    public static boolean isInReach(VitalDeltaBroadcastMessage attack, Vector3 target) {
        return attack.getReach() <= 0
                || target == null
                || isInArea(attack.getSourcePosition(), attack.getReach(), target);
    }

    /** Whether somebody who stands at the position is hit by an attack on the area */
    public static boolean isInArea(Vector3 center, double radius, Vector3 position) {
        if (center == null || position == null) return false;
        double dx = position.getX() - center.getX();
        double dz = position.getZ() - center.getZ();
        double dy = Math.clamp(center.getY(), position.getY(), position.getY() + BODY_HEIGHT) - center.getY();
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }
}
