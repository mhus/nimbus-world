package de.mhus.nimbus.world.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.dto.PlayerItemDto;
import de.mhus.nimbus.world.shared.region.RItemService;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PlayerItemDtoServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1");

    private final RItemService itemService = mock(RItemService.class);
    private final PlayerItemDtoService dtos = new PlayerItemDtoService(itemService);

    @Test
    void thePlayerSeesWhatAWornWeaponStillDoes() {
        sword(0.5);

        PlayerItemDto dto = dtos.of(WORLD, "sword~a", 1);

        assertThat(dto.title()).isEqualTo("Iron Sword");
        assertThat(dto.condition()).isEqualTo(0.5);
        assertThat(dto.wearableSlots()).containsExactly("HAND");
        assertThat(dto.shortcut()).isTrue();
        assertThat(dto.values().physicalDamage()).isCloseTo(9, within(0.001));
        assertThat(dto.values().accuracy()).isCloseTo(0.1, within(0.001));
        assertThat(dto.values().physicalDefense()).isNull();
    }

    @Test
    void aBrokenWeaponDoesNothing() {
        sword(0);

        assertThat(dtos.of(WORLD, "sword~a", 1).values().physicalDamage()).isNull();
    }

    @Test
    void theServerDataStaysOnTheServer() {
        sword(1);

        String json = new ObjectMapper().writeValueAsString(dtos.of(WORLD, "sword~a", 1));

        assertThat(json)
                .contains("\"physicalDamage\":12.0")
                .doesNotContain("effects", "secret", "buyPrice", "magicalDamage");
    }

    @Test
    void anUnknownItemIsShownByItsId() {
        when(itemService.resolve(WORLD, "gone")).thenReturn(Optional.empty());

        var items = dtos.ofChest(
                WORLD, List.of(ItemRef.builder().itemId("gone").amount(3).build()));

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.title()).isEqualTo("gone");
            assertThat(item.amount()).isEqualTo(3);
            assertThat(item.condition()).isNull();
        });
    }

    private void sword(double condition) {
        when(itemService.resolve(WORLD, "sword~a"))
                .thenReturn(Optional.of(WItem.builder()
                        .name("sword~a")
                        .templateId("sword")
                        .condition(condition)
                        .publicData(Item.builder()
                                .name("sword~a")
                                .title("Iron Sword")
                                .type("weapon")
                                .parameters(Map.of("wearingSlot", "HAND", "shortcut", "true"))
                                .build())
                        .server(Map.of(
                                "action", "attack",
                                "effects", "physical.damage:12,physical.accuracy:0.1",
                                "secret", "x"))
                        .build()));
    }
}
