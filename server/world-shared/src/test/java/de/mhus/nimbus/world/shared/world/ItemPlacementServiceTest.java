package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.redis.ItemBlockUpdatePublisher;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ItemPlacementServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1");

    private final WItemPositionService positions = mock(WItemPositionService.class);
    private final RItemService items = mock(RItemService.class);
    private final ItemPlacementService placement =
            new ItemPlacementService(positions, mock(ItemBlockUpdatePublisher.class), items);

    @BeforeEach
    void setUp() {
        when(positions.put(any(), any(), anyInt()))
                .thenAnswer(call ->
                        WItemPosition.builder().publicData(call.getArgument(1)).build());
        when(items.resolve(WORLD, "wood")).thenReturn(item("material"));
        when(items.resolve(WORLD, "sword~a")).thenReturn(item("weapon"));
    }

    @Test
    void onlyStacksShowHowManyTheyAre() {
        assertThat(placedAmount("wood", 0)).isEqualTo(1);
        assertThat(placedAmount("wood", 5)).isEqualTo(5);
        assertThat(placedAmount("sword~a", 1)).isZero();
    }

    private int placedAmount(String itemId, int amount) {
        ItemBlockRef ref = ItemBlockRef.builder().name(itemId).amount(amount).build();
        return placement.put(WORLD, ref, 0).getPublicData().getAmount();
    }

    private static Optional<WItem> item(String type) {
        return Optional.of(
                WItem.builder().publicData(Item.builder().type(type).build()).build());
    }
}
