package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.world.WItem;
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

    private static final double MAX_AREA_RADIUS = 16.0;
    private static final double MAX_AREA_DELAY = 30.0;
    private static final double DEFAULT_AREA_FALLOFF = 0.5;

    /** Who stands this near to the center is hit by the full damage */
    private static final double BODY_RADIUS = 0.5;

    /** An area hits the whole body, not only the feet */
    private static final double BODY_HEIGHT = 1.8;

    /** Whether the weapon is made for a distance (server property rangeType) */
    public static boolean isRanged(WItem weapon) {
        return weapon != null
                && weapon.getServer() != null
                && StringUtils.contains(weapon.getServer().get("rangeType"), "ranged");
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

    /** Share of the damage that is lost from the center to the edge of the area (server property area_falloff, 0-1) */
    public static double getAreaFalloff(WItem weapon) {
        if (weapon == null || weapon.getServer() == null || getAreaRadius(weapon) <= 0) return 0;
        return Math.clamp(NumberUtils.toDouble(weapon.getServer().get("area_falloff"), DEFAULT_AREA_FALLOFF), 0, 1);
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
     * Whether the target of an attack is at a distance at which the weapon works. This is checked where the target is
     * simulated, only there its position is known.
     *
     * @param target position, null if it is not known, then it can be hit
     */
    public static boolean isInReach(VitalDeltaBroadcastMessage attack, Vector3 target) {
        return !dependsOnDistance(attack, target)
                || attack.getWeaponRange().allows(distance(attack.getSourcePosition(), target));
    }

    /** The attack as it arrives at the target: some weapons hit less often the farther away it is. */
    public static VitalDeltaBroadcastMessage atTarget(VitalDeltaBroadcastMessage attack, Vector3 target) {
        return dependsOnDistance(attack, target)
                ? withAccuracy(attack, attack.getWeaponRange().accuracyAt(distance(attack.getSourcePosition(), target)))
                : attack;
    }

    private static VitalDeltaBroadcastMessage withAccuracy(VitalDeltaBroadcastMessage attack, double factor) {
        return attack.toBuilder()
                .physicalAccuracy(attack.getPhysicalAccuracy() * factor)
                .magicalAccuracy(attack.getMagicalAccuracy() * factor)
                .build();
    }

    private static boolean dependsOnDistance(VitalDeltaBroadcastMessage attack, Vector3 target) {
        return attack.getWeaponRange() != null && attack.getSourcePosition() != null && target != null;
    }

    /**
     * The attack on an area as it arrives at somebody who stands in it: the nearer to the center, the more damage. It does
     * not matter where the attacker is.
     */
    public static VitalDeltaBroadcastMessage atTargetInArea(
            VitalDeltaBroadcastMessage attack, String targetEntityId, Vector3 target) {
        double factor = areaDamageAt(attack, distance(attack.getCenter(), target));
        var builder = attack.toBuilder()
                .type(VitalDeltaBroadcastMessage.TYPE_ATTACK)
                .targetEntityId(targetEntityId)
                .clearDamages();
        for (DamageType type : DamageType.values()) {
            builder.damage(type, attack.damageOf(type) * factor);
        }
        return builder.build();
    }

    private static double areaDamageAt(VitalDeltaBroadcastMessage attack, double distance) {
        double way = attack.getRadius() - BODY_RADIUS;
        if (way <= 0) return 1;
        return 1 - attack.getAreaFalloff() * Math.clamp((distance - BODY_RADIUS) / way, 0, 1);
    }

    /** Whether somebody who stands at the position is hit by an attack on the area */
    public static boolean isInArea(Vector3 center, double radius, Vector3 position) {
        if (center == null || position == null) return false;
        return distance(center, position) <= radius;
    }

    /** Distance from a point to the body of somebody who stands at the position */
    public static double distance(Vector3 point, Vector3 position) {
        double dx = position.getX() - point.getX();
        double dz = position.getZ() - point.getZ();
        double dy = Math.clamp(point.getY(), position.getY(), position.getY() + BODY_HEIGHT) - point.getY();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
