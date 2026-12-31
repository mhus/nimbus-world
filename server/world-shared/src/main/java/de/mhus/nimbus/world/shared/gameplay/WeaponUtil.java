package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

/**
 * Properties of weapons that are used by players and NPCs.
 */
@UtilityClass
public class WeaponUtil {

    /** Reach of a hand in blocks, the client uses the same value */
    public static final double DEFAULT_RANGE = 5.0;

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
}
