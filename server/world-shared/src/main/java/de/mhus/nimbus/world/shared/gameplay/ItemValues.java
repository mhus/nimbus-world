package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.world.shared.world.WItem;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;

/**
 * What an item does for the one who wears or uses it, depending on its condition.
 */
@UtilityClass
public class ItemValues {

    public static final String CATEGORY_WEAPON = "weapon";

    private static final String ACTION_ATTACK = "attack";
    private static final String ACTION_EFFECT = "effect";

    /** What every use costs, for weapons and effects */
    public static final String PROPERTY_COST = "cost";

    private static final String PROPERTY_DAMAGE_TYPE = "damageType";

    private static final String SOURCE_ITEM = "item:";

    /** What is left of an item shortly before it breaks */
    private static final double MIN_FACTOR = 0.5;

    /** Attack stats that do not belong to a type of damage */
    private static final Set<String> COMMON_ATTACK_STATS = Set.of("attackSpeed", "critChance", "critMultiplier");

    /** What an item does as long as it is worn, by stat: the effects without a duration, nothing if it is broken. Damage and defense get lower when it is worn. */
    public static Map<String, Double> effects(WItem item) {
        Map<String, Double> effects = new LinkedHashMap<>();
        if (item == null || item.getServer() == null || item.broken()) return effects;
        for (ActiveEffect effect : ActiveEffect.parseAll(item.getServer().get("effects"), sourceOf(item))) {
            if (effect.isUsable()) continue;
            effects.merge(effect.getStat(), effect.getValue() * factorOf(item, effect.getStat()), Double::sum);
        }
        return effects;
    }

    /**
     * What happens to the one who uses the item, e.g. raises a shield: the effects that have a duration or that are
     * instant. Nothing if it is broken. Damage and defense get lower when it is worn.
     */
    public static List<ActiveEffect> useEffects(WItem item) {
        if (item == null || item.getServer() == null || item.broken()) return List.of();
        List<ActiveEffect> effects = ActiveEffect.parseAll(item.getServer().get("effects"), sourceOf(item)).stream()
                .filter(ActiveEffect::isUsable)
                .toList();
        effects.forEach(effect -> effect.setValue(effect.getValue() * factorOf(item, effect.getStat())));
        return effects;
    }

    /** What every use of the item costs, e.g. adrenaline or mana */
    public static List<VitalCost> costs(WItem item) {
        return item == null || item.getServer() == null
                ? List.of()
                : VitalCost.parseAll(item.getServer().get(PROPERTY_COST));
    }

    /** Source of the effects of an item, see {@link ActiveEffect#getSource()} */
    public static String sourceOf(WItem item) {
        return SOURCE_ITEM + item.getName();
    }

    /** @return id of the item that has caused the effect, null if it was something else */
    public static String itemIdOf(ActiveEffect effect) {
        return Strings.CS.startsWith(effect.getSource(), SOURCE_ITEM)
                ? effect.getSource().substring(SOURCE_ITEM.length())
                : null;
    }

    /** Whether the stat protects against attacks */
    public static boolean isDefenseStat(String stat) {
        return Strings.CS.containsAny(stat, ".defense", ".evasion");
    }

    private static double factorOf(WItem item, String stat) {
        return Strings.CS.endsWithAny(stat, ".damage", ".defense", ".evasion") ? conditionFactor(item) : 1;
    }

    /** Whether the stat belongs to an attack, a weapon gives it only to the attacks made with it */
    public static boolean isAttackStat(String stat) {
        return COMMON_ATTACK_STATS.contains(stat)
                || Strings.CS.endsWithAny(stat, ".damage", ".damagePercent", ".accuracy");
    }

    public static boolean isWeapon(WItem item) {
        return hasAction(item, ACTION_ATTACK);
    }

    /**
     * Types of damage the item protects against: what it has a defense or an evasion for, worn or after it was used,
     * and what its property damageType tells. Physical if it tells nothing.
     */
    public static Set<DamageType> protectedTypes(WItem item) {
        Set<String> stats = new HashSet<>(effects(item).keySet());
        useEffects(item).forEach(effect -> stats.add(effect.getStat()));
        String declared = item == null || item.getServer() == null
                ? ""
                : StringUtils.defaultString(item.getServer().get(PROPERTY_DAMAGE_TYPE));
        Set<DamageType> types = EnumSet.noneOf(DamageType.class);
        for (DamageType type : DamageType.values()) {
            if (declared.contains(type.getId())
                    || stats.stream().anyMatch(stat -> isDefenseStat(stat) && stat.startsWith(type.getId() + "."))) {
                types.add(type);
            }
        }
        return types.isEmpty() ? EnumSet.of(DamageType.PHYSICAL) : types;
    }

    /** Whether using the item starts effects instead of an attack */
    public static boolean hasUseEffect(WItem item) {
        return hasAction(item, ACTION_EFFECT);
    }

    private static boolean hasAction(WItem item, String action) {
        return item != null
                && item.getServer() != null
                && action.equals(item.getServer().get("action"));
    }

    /**
     * Whether the item attacks or has an effect without being worn, e.g. a flask that is thrown, a potion or a scroll.
     * Every use takes one of the stack, the condition of a unique one is its charge.
     */
    public static boolean isUsedUp(WItem item) {
        return (isWeapon(item) || hasUseEffect(item)) && !Hands.isWearable(item);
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
