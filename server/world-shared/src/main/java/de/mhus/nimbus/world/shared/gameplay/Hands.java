package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.generated.types.ShortcutDefinition;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;

/**
 * A player has two pairs of hands, only one of them is in use. What the other one holds does nothing.
 * The shortcuts of the left and the right hand always use the active pair.
 */
@UtilityClass
public class Hands {

    /** Shortcut types */
    public static final String LEFT = "left_hand";

    public static final String RIGHT = "right_hand";

    /** Public parameter of an item that needs both hands */
    public static final String PARAMETER_TWO_HANDED = "twoHanded";

    /** Public parameter of an item with the place where it is worn */
    private static final String PARAMETER_WEARING_SLOT = "wearingSlot";

    private static final String WEARING_SLOT_HAND = "HAND";

    private static final Set<WEARABLE_SLOT> FIRST_PAIR = Set.of(WEARABLE_SLOT.LEFT_HAND_1, WEARABLE_SLOT.RIGHT_HAND_1);
    private static final Set<WEARABLE_SLOT> SECOND_PAIR = Set.of(WEARABLE_SLOT.LEFT_HAND_2, WEARABLE_SLOT.RIGHT_HAND_2);

    /** @return 1 or 2 */
    public static int activePair(PlayerBackpack backpack) {
        return backpack != null && Integer.valueOf(2).equals(backpack.getActiveHandPair()) ? 2 : 1;
    }

    public static int otherPair(int pair) {
        return pair == 2 ? 1 : 2;
    }

    public static boolean isHand(WEARABLE_SLOT slot) {
        return FIRST_PAIR.contains(slot) || SECOND_PAIR.contains(slot);
    }

    /** Whether what is worn there has an effect, everything except the hands that are not in use */
    public static boolean isInUse(PlayerBackpack backpack, WEARABLE_SLOT slot) {
        return !isHand(slot) || (activePair(backpack) == 2 ? SECOND_PAIR : FIRST_PAIR).contains(slot);
    }

    /** The other hand of the same pair, null if the slot is no hand */
    public static WEARABLE_SLOT partnerOf(WEARABLE_SLOT slot) {
        return switch (slot) {
            case LEFT_HAND_1 -> WEARABLE_SLOT.RIGHT_HAND_1;
            case RIGHT_HAND_1 -> WEARABLE_SLOT.LEFT_HAND_1;
            case LEFT_HAND_2 -> WEARABLE_SLOT.RIGHT_HAND_2;
            case RIGHT_HAND_2 -> WEARABLE_SLOT.LEFT_HAND_2;
            default -> null;
        };
    }

    public static boolean isTwoHanded(WItem item) {
        return Boolean.parseBoolean(parameter(item, PARAMETER_TWO_HANDED));
    }

    /** Whether the item can only be used when a hand holds it. Others, e.g. a flask, are used out of the backpack. */
    public static boolean needsHand(WItem item) {
        return WEARING_SLOT_HAND.equals(parameter(item, PARAMETER_WEARING_SLOT));
    }

    /** Whether the item is made to be worn or held */
    public static boolean isWearable(WItem item) {
        return StringUtils.isNotBlank(parameter(item, PARAMETER_WEARING_SLOT));
    }

    /** Whether the item is worn where it has an effect */
    public static boolean isInUse(PlayerBackpack backpack, String itemId) {
        return itemId != null
                && backpack != null
                && backpack.getWearingItemIds() != null
                && backpack.getWearingItemIds().entrySet().stream()
                        .anyMatch(worn -> isInUse(backpack, worn.getKey()) && itemId.equals(worn.getValue()));
    }

    /** Whether one of the hands in use holds the item */
    public static boolean isHeld(PlayerBackpack backpack, String itemId) {
        return itemId != null
                && backpack != null
                && backpack.getWearingItemIds() != null
                && backpack.getWearingItemIds().entrySet().stream()
                        .anyMatch(worn -> isHand(worn.getKey())
                                && isInUse(backpack, worn.getKey())
                                && itemId.equals(worn.getValue()));
    }

    /**
     * What a hand of the active pair uses. A two-handed item is used by both hands.
     *
     * @param type  {@link #LEFT} or {@link #RIGHT}
     * @param items finds the data of an item, null if it is unknown
     * @return id of the item, null if the hand is empty
     */
    public static String itemIn(PlayerBackpack backpack, String type, Function<String, WItem> items) {
        if (backpack == null || backpack.getWearingItemIds() == null) return null;
        WEARABLE_SLOT slot = slotOf(type, activePair(backpack));
        String itemId = backpack.getWearingItemIds().get(slot);
        if (itemId != null) return itemId;
        String otherItemId = backpack.getWearingItemIds().get(partnerOf(slot));
        return otherItemId != null && isTwoHanded(items.apply(otherItemId)) ? otherItemId : null;
    }

    /**
     * The shortcuts of a player, the given ones are not changed. Left and right mouse button use the hands as long as
     * nothing else is assigned to them.
     */
    public static Map<String, ShortcutDefinition> withDefaultShortcuts(Map<String, ShortcutDefinition> shortcuts) {
        Map<String, ShortcutDefinition> result = new HashMap<>();
        result.put("click0", shortcut(LEFT, "Left Hand", "n:textures/hands/left_hand_1.png"));
        result.put("click2", shortcut(RIGHT, "Right Hand", "n:textures/hands/right_hand_1.png"));
        if (shortcuts != null) {
            shortcuts.forEach((key, shortcut) -> {
                if (shortcut != null) result.put(key, shortcut);
            });
        }
        return result;
    }

    private static String parameter(WItem item, String name) {
        return item == null
                        || item.getPublicData() == null
                        || item.getPublicData().getParameters() == null
                ? null
                : item.getPublicData().getParameters().get(name);
    }

    private static WEARABLE_SLOT slotOf(String type, int pair) {
        boolean left = LEFT.equals(type);
        if (pair == 2) return left ? WEARABLE_SLOT.LEFT_HAND_2 : WEARABLE_SLOT.RIGHT_HAND_2;
        return left ? WEARABLE_SLOT.LEFT_HAND_1 : WEARABLE_SLOT.RIGHT_HAND_1;
    }

    private static ShortcutDefinition shortcut(String type, String name, String iconPath) {
        return ShortcutDefinition.builder()
                .type(type)
                .name(name)
                .iconPath(iconPath)
                .wait(0)
                .build();
    }
}
