package de.mhus.nimbus.world.shared.region;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.PlayerInfo;
import de.mhus.nimbus.generated.types.ShortcutDefinition;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;

class InventoryServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1");

    private final RCharacterService characterService = mock(RCharacterService.class);
    private final RItemService itemService = mock(RItemService.class);
    private final InventoryService inventory = new InventoryService(characterService, itemService);

    @BeforeEach
    void setUp() {
        when(itemService.resolve(WORLD, "wood")).thenReturn(Optional.of(template("material", Map.of())));
        when(itemService.resolve(WORLD, "sword")).thenReturn(Optional.of(template("weapon", Map.of())));
        when(itemService.create(WORLD, "sword"))
                .thenAnswer(call ->
                        RItem.builder().itemId(ItemIds.newInstanceId("sword")).build());
        when(characterService.addBackpackItem(anyString(), anyString(), anyInt()))
                .thenReturn(true);
        when(characterService.removeBackpackItem(anyString(), anyString(), anyInt()))
                .thenReturn(true);
    }

    @Test
    void stacksAreCounted() {
        assertThat(inventory.give("c1", WORLD, "wood", 5)).isTrue();

        verify(characterService).addBackpackItem("c1", "wood", 5);
        verify(itemService, never()).create(any(), any());
    }

    @Test
    void everyWeaponIsAnItemOfItsOwn() {
        assertThat(inventory.give("c1", WORLD, "sword", 2)).isTrue();

        verify(itemService, times(2)).create(WORLD, "sword");
        verify(characterService, times(2)).addBackpackItem(anyString(), startsWith("sword~"), anyInt());
    }

    @Test
    void anItemReplacesOnlyWhatIsInItsSlot() {
        var character = wearing(Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword", WEARABLE_SLOT.RIGHT_HAND_1, "shield"));

        inventory.equip(character, WORLD, "axe", WEARABLE_SLOT.LEFT_HAND_1);

        verify(characterService)
                .equipItem(
                        "c1",
                        "axe",
                        WEARABLE_SLOT.LEFT_HAND_1,
                        Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword", WEARABLE_SLOT.RIGHT_HAND_1, "shield"),
                        Set.of(WEARABLE_SLOT.LEFT_HAND_1));
    }

    @Test
    void aTwoHandedItemNeedsBothHandsOfThePair() {
        Item bow = Item.builder()
                .type("weapon")
                .parameters(Map.of(Hands.PARAMETER_TWO_HANDED, "true"))
                .build();
        when(itemService.resolve(WORLD, "bow"))
                .thenReturn(Optional.of(WItem.builder().publicData(bow).build()));
        var character = wearing(Map.of(
                WEARABLE_SLOT.LEFT_HAND_1, "sword",
                WEARABLE_SLOT.RIGHT_HAND_1, "shield",
                WEARABLE_SLOT.LEFT_HAND_2, "bow"));

        inventory.equip(character, WORLD, "bow", WEARABLE_SLOT.LEFT_HAND_1);
        inventory.equip(character, WORLD, "axe", WEARABLE_SLOT.RIGHT_HAND_2);

        verify(characterService)
                .equipItem(
                        "c1",
                        "bow",
                        WEARABLE_SLOT.LEFT_HAND_1,
                        Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword", WEARABLE_SLOT.RIGHT_HAND_1, "shield"),
                        Set.of(WEARABLE_SLOT.LEFT_HAND_1, WEARABLE_SLOT.RIGHT_HAND_1));
        Map<WEARABLE_SLOT, String> expected = new HashMap<>();
        expected.put(WEARABLE_SLOT.LEFT_HAND_2, "bow");
        expected.put(WEARABLE_SLOT.RIGHT_HAND_2, null);
        verify(characterService)
                .equipItem(
                        "c1",
                        "axe",
                        WEARABLE_SLOT.RIGHT_HAND_2,
                        expected,
                        Set.of(WEARABLE_SLOT.LEFT_HAND_2, WEARABLE_SLOT.RIGHT_HAND_2));
    }

    private static RCharacter wearing(Map<WEARABLE_SLOT, String> worn) {
        RCharacter character = new RCharacter();
        character.setId("c1");
        character.setBackpack(PlayerBackpack.builder().wearingItemIds(worn).build());
        return character;
    }

    @Test
    void aUniqueItemKeepsItsIdentity() {
        assertThat(inventory.give("c1", WORLD, "sword~a", 1)).isTrue();
        assertThat(inventory.give("c1", WORLD, "sword~a", 2)).isFalse();

        verify(characterService).addBackpackItem("c1", "sword~a", 1);
        verify(itemService, never()).create(any(), any());
    }

    @Test
    void anEditorAddsNewItemsAndDeletesMissingOnes() {
        RCharacter character = new RCharacter();
        character.setRegionId("r1");
        character.setPublicData(PlayerInfo.builder()
                .shortcuts(new HashMap<>(Map.of(
                        "key1", ShortcutDefinition.builder().itemId("sword~a").build(),
                        "key2", ShortcutDefinition.builder().itemId("sword~b").build())))
                .build());
        character.setBackpack(PlayerBackpack.builder()
                .itemIds(Map.of("sword~a", 1, "sword~b", 1))
                .wearingItemIds(Map.of(WEARABLE_SLOT.BODY, "armor~a"))
                .build());
        WorldId region = WorldId.unchecked("@region:r1");
        when(itemService.resolve(region, "sword")).thenReturn(Optional.of(template("weapon", Map.of())));
        when(itemService.create(region, "sword"))
                .thenAnswer(call ->
                        RItem.builder().itemId(ItemIds.newInstanceId("sword")).build());

        inventory.replaceBackpack(
                character,
                PlayerBackpack.builder()
                        .itemIds(Map.of("wood", 4, "sword", 2, "armor~a", 1))
                        .wearingItemIds(Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword~b"))
                        .build());

        assertThat(character.getBackpack().getItemIds())
                .hasSize(4)
                .containsEntry("wood", 4)
                .containsEntry("armor~a", 1)
                .doesNotContainKey("sword");
        assertThat(character.getBackpack().getWearingItemIds()).isEqualTo(Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword~b"));
        assertThat(character.getPublicData().getShortcuts()).containsOnlyKeys("key2");
        verify(characterService).updateCharater(character);
        verify(itemService).delete("r1", "sword~a");
        verify(itemService, times(1)).delete(any(), any());
    }

    @Test
    void newItemsAreDeletedIfTheCharacterCannotBeSaved() {
        RCharacter character = new RCharacter();
        character.setRegionId("r1");
        character.setBackpack(
                PlayerBackpack.builder().itemIds(Map.of("sword~a", 1)).build());
        WorldId region = WorldId.unchecked("@region:r1");
        when(itemService.resolve(region, "sword")).thenReturn(Optional.of(template("weapon", Map.of())));
        when(itemService.create(region, "sword"))
                .thenReturn(RItem.builder().itemId("sword~new").build());
        doThrow(new OptimisticLockingFailureException("changed"))
                .when(characterService)
                .updateCharater(character);

        assertThatThrownBy(() -> inventory.replaceBackpack(
                        character,
                        PlayerBackpack.builder().itemIds(Map.of("sword", 1)).build()))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(itemService).delete("r1", "sword~new");
        verify(itemService, never()).delete("r1", "sword~a");
    }

    @Test
    void anEditorCannotCopyUniqueItems() {
        RCharacter character = new RCharacter();
        character.setRegionId("r1");
        character.setBackpack(
                PlayerBackpack.builder().itemIds(Map.of("sword~a", 1)).build());

        PlayerBackpack foreign =
                PlayerBackpack.builder().itemIds(Map.of("sword~other", 1)).build();
        PlayerBackpack twice = PlayerBackpack.builder()
                .itemIds(Map.of("sword~a", 1))
                .wearingItemIds(Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword~a"))
                .build();

        assertThatThrownBy(() -> inventory.replaceBackpack(character, foreign))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inventory.replaceBackpack(character, twice))
                .isInstanceOf(IllegalArgumentException.class);
        verify(characterService, never()).updateCharater(any());
    }

    @Test
    void theWorstItemIsTakenForARecipe() {
        character(Map.of("sword~a", 1, "sword~b", 1, "wood", 3));
        when(itemService.findAll(any(), any()))
                .thenReturn(List.of(
                        RItem.builder().itemId("sword~a").condition(0.9).build(),
                        RItem.builder().itemId("sword~b").condition(0.2).build()));

        assertThat(inventory.takeByTemplate("c1", "sword", 1)).isEqualTo(Map.of("sword~b", 1));
        assertThat(inventory.takeByTemplate("c1", "wood", 2)).isEqualTo(Map.of("wood", 2));
        assertThat(inventory.takeByTemplate("c1", "sword", 3)).isEmpty();
    }

    @Test
    void theTemplateDecidesWhatIsUnique() {
        assertThat(RItemService.isUnique(template("tool", Map.of()))).isTrue();
        assertThat(RItemService.isUnique(template("tool", Map.of("unique", "false"))))
                .isFalse();
        assertThat(RItemService.isUnique(template("material", Map.of("unique", "true"))))
                .isTrue();
        assertThat(RItemService.isUnique(null)).isFalse();
    }

    private void character(Map<String, Integer> items) {
        RCharacter character = new RCharacter("u", "r1", "c");
        character.setBackpack(PlayerBackpack.builder().itemIds(items).build());
        when(characterService.getCharacter("c1")).thenReturn(Optional.of(character));
    }

    private static WItem template(String type, Map<String, String> server) {
        return WItem.builder()
                .publicData(Item.builder().type(type).build())
                .server(server)
                .build();
    }
}
