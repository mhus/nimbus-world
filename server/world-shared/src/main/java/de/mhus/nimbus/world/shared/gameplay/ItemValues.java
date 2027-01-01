package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.world.WItem;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;

/**
 * What an item does for the one who wears or uses it, depending on its condition.
 */
@UtilityClass
public class ItemValues {

    public static final String CATEGORY_WEAPON = "weapon";

    private static final String ACTION_ATTACK = "attack";

    /** What is left of an item shortly before it breaks */
    private static final double MIN_FACTOR = 0.5;

    private static final Set<String> ATTACK_STATS = Set.of(
            "physical.damage",
            "physical.damagePercent",
            "physical.accuracy",
            "magical.damage",
            "magical.damagePercent",
            "magical.accuracy",
            "attackSpeed",
            "critChance",
            "critMultiplier");
    private static final Set<String> WORN_STATS = Set.of(
            "physical.damage",
            "magical.damage",
            "physical.defense",
            "physical.evasion",
            "magical.defense",
            "magical.evasion");

    /** Lasting effects of an item by stat, nothing if it is broken. Damage and defense get lower when it is worn. */
    public static Map<String, Double> effects(WItem item) {
        Map<String, Double> effects = new LinkedHashMap<>();
        if (item == null || item.getServer() == null || item.broken()) return effects;
        for (String definition :
                StringUtils.split(StringUtils.defaultString(item.getServer().get("effects")), ',')) {
            if (StringUtils.isBlank(definition)) continue;
            ActiveEffect effect;
            try {
                effect = ActiveEffect.parse(definition.trim(), "item:" + item.getName());
            } catch (IllegalArgumentException e) {
                continue; // e.g. the name of an effect without a value
            }
            if (!effect.isPermanent() || effect.isInstant()) continue;
            double factor = WORN_STATS.contains(effect.getStat()) ? conditionFactor(item) : 1;
            effects.merge(effect.getStat(), effect.getValue() * factor, Double::sum);
        }
        return effects;
    }

    /** Whether the stat belongs to an attack, a weapon gives it only to the attacks made with it */
    public static boolean isAttackStat(String stat) {
        return ATTACK_STATS.contains(stat);
    }

    public static boolean isWeapon(WItem item) {
        return item != null
                && item.getServer() != null
                && ACTION_ATTACK.equals(item.getServer().get("action"));
    }

    /**
     * Whether the item attacks without being held, e.g. a flask that is thrown or a scroll. Every use takes one of the
     * stack, the condition of a unique one is its charge.
     */
    public static boolean isUsedUp(WItem item) {
        return isWeapon(item) && !Hands.needsHand(item);
    }

    /**
     * 1.0 for a new item down to 0.5 shortly before it breaks, a broken one is useless. What is left of a charge does
     * not matter as long as there is some.
     */
    public static double conditionFactor(WItem item) {
        if (item == null || item.getCondition() == null) return 1;
        if (!item.broken() && isUsedUp(item)) return 1;
        return item.broken() ? 0 : MIN_FACTOR + (1 - MIN_FACTOR) * item.getCondition();
    }

    /** What has to be repaired: weapon, armor, tool, scroll ... */
    public static String category(WItem item) {
        if (isWeapon(item) && !isUsedUp(item)) return CATEGORY_WEAPON;
        return item == null || item.getPublicData() == null
                ? ""
                : StringUtils.defaultString(item.getPublicData().getType());
    }
}
