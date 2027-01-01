package de.mhus.nimbus.world.shared.region;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
    void aUniqueItemKeepsItsIdentity() {
        assertThat(inventory.give("c1", WORLD, "sword~a", 1)).isTrue();
        assertThat(inventory.give("c1", WORLD, "sword~a", 2)).isFalse();

        verify(characterService).addBackpackItem("c1", "sword~a", 1);
        verify(itemService, never()).create(any(), any());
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
