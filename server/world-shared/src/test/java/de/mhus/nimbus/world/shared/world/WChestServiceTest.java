package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class WChestServiceTest {

    private final WChestRepository repository = mock(WChestRepository.class);
    private final RItemService itemService = mock(RItemService.class);
    private final WChestService chests = new WChestService(repository, mock(MongoTemplate.class), itemService);

    @Test
    void theChestOfAnInstanceHasItsOwnItems() {
        when(repository.findByWorldIdAndName(anyString(), anyString())).thenReturn(Optional.empty());
        when(itemService.copy(any(), anyString())).thenAnswer(call -> call.getArgument(1));
        when(itemService.copy(any(), eq("sword~a"))).thenReturn("sword~b");
        WChest chest = WChest.builder()
                .worldId("r1:w1")
                .name("chest")
                .items(List.of(ref("sword~a", 1), ref("wood", 7)))
                .build();

        WChest copy = chests.ensureCowCopy("r1:w1::i1", chest);

        assertThat(copy.getWorldId()).isEqualTo("r1:w1::i1");
        assertThat(copy.getItems()).extracting(ItemRef::getItemId).containsExactly("sword~b", "wood");
        assertThat(copy.getItems()).extracting(ItemRef::getAmount).containsExactly(1, 7);
        assertThat(chest.getItems()).extracting(ItemRef::getItemId).containsExactly("sword~a", "wood");
    }

    private static ItemRef ref(String itemId, int amount) {
        return ItemRef.builder().itemId(itemId).amount(amount).build();
    }
}
