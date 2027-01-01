package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.ShortcutDefinition;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HandsTest {

    private static final Map<String, WItem> ITEMS =
            Map.of("sword", item(Map.of()), "bow", item(Map.of(Hands.PARAMETER_TWO_HANDED, "true")));

    @Test
    void theFirstPairIsInUseUntilItIsSwitched() {
        assertThat(Hands.activePair(null)).isEqualTo(1);
        assertThat(Hands.activePair(new PlayerBackpack())).isEqualTo(1);
        assertThat(Hands.activePair(hands(2, Map.of()))).isEqualTo(2);
        assertThat(Hands.otherPair(1)).isEqualTo(2);
        assertThat(Hands.otherPair(2)).isEqualTo(1);
    }

    @Test
    void onlyTheActiveHandsAreInUse() {
        var backpack = hands(2, Map.of());

        assertThat(Hands.isInUse(backpack, WEARABLE_SLOT.LEFT_HAND_2)).isTrue();
        assertThat(Hands.isInUse(backpack, WEARABLE_SLOT.LEFT_HAND_1)).isFalse();
        assertThat(Hands.isInUse(backpack, WEARABLE_SLOT.HEAD)).isTrue();
    }

    @Test
    void aHandUsesWhatTheActivePairHolds() {
        var worn = Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword", WEARABLE_SLOT.RIGHT_HAND_2, "bow");

        assertThat(Hands.itemIn(hands(1, worn), Hands.LEFT, ITEMS::get)).isEqualTo("sword");
        assertThat(Hands.itemIn(hands(1, worn), Hands.RIGHT, ITEMS::get)).isNull();
        assertThat(Hands.itemIn(hands(2, worn), Hands.RIGHT, ITEMS::get)).isEqualTo("bow");
    }

    @Test
    void aTwoHandedItemIsUsedByBothHands() {
        var backpack = hands(1, Map.of(WEARABLE_SLOT.RIGHT_HAND_1, "bow"));

        assertThat(Hands.itemIn(backpack, Hands.LEFT, ITEMS::get)).isEqualTo("bow");
    }

    @Test
    void theMouseButtonsUseTheHandsUnlessThePlayerHasAssignedSomething() {
        var own = ShortcutDefinition.builder().type("use").itemId("apple").build();

        var shortcuts = Hands.withDefaultShortcuts(Map.of("click0", own, "key1", own));

        assertThat(shortcuts.get("click0")).isSameAs(own);
        assertThat(shortcuts.get("key1")).isSameAs(own);
        assertThat(shortcuts.get("click2").getType()).isEqualTo(Hands.RIGHT);
        assertThat(Hands.withDefaultShortcuts(null).get("click0").getType()).isEqualTo(Hands.LEFT);
    }

    @Test
    void anItemIsHeldByTheActivePairOnly() {
        var worn = Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword", WEARABLE_SLOT.HEAD, "cap");

        assertThat(Hands.isHeld(hands(1, worn), "sword")).isTrue();
        assertThat(Hands.isHeld(hands(2, worn), "sword")).isFalse();
        assertThat(Hands.isHeld(hands(1, worn), "cap")).isFalse();
        assertThat(Hands.isHeld(null, "sword")).isFalse();
    }

    @Test
    void onlyItemsForTheHandsNeedAHand() {
        assertThat(Hands.needsHand(item(Map.of("wearingSlot", "HAND")))).isTrue();
        assertThat(Hands.needsHand(item(Map.of("wearingSlot", "HEAD")))).isFalse();
        assertThat(Hands.needsHand(item(Map.of()))).isFalse();
        assertThat(Hands.needsHand(null)).isFalse();
    }

    private static PlayerBackpack hands(int pair, Map<WEARABLE_SLOT, String> worn) {
        return PlayerBackpack.builder()
                .activeHandPair(pair)
                .wearingItemIds(worn)
                .build();
    }

    private static WItem item(Map<String, String> parameters) {
        return WItem.builder()
                .publicData(Item.builder().parameters(parameters).build())
                .build();
    }
}
