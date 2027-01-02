package de.mhus.nimbus.world.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.ExchangeOffer.SelectedItem;
import de.mhus.nimbus.world.shared.region.InventoryService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.sector.RUser;
import de.mhus.nimbus.world.shared.sector.RUserService;
import de.mhus.nimbus.world.shared.world.WChest;
import de.mhus.nimbus.world.shared.world.WChestService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlayerExchangeServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1");
    private static final PlayerId ANNA = PlayerId.of("@ua:anna").orElseThrow();
    private static final PlayerId BERT = PlayerId.of("@ub:bert").orElseThrow();

    @Mock
    private WChestService chests;

    @Mock
    private InventoryService inventory;

    @Mock
    private RCharacterService characters;

    @Mock
    private RUserService users;

    private PlayerExchangeService exchange;
    private ExchangeOffer anna;
    private ExchangeOffer bert;

    @BeforeEach
    void setUp() {
        exchange = new PlayerExchangeService(chests, new ChestTransferService(chests, inventory), characters, users);
        player(ANNA, "anna");
        player(BERT, "bert");
        when(characters.changeSilver(anyString(), anyLong())).thenReturn(true);
        when(users.changeGold(any(), anyLong())).thenReturn(true);
        when(inventory.give(anyString(), any(), anyString(), anyInt())).thenReturn(true);
        when(chests.putItem(anyString(), any())).thenReturn(true);
        when(chests.takeItem(anyString(), anyString(), anyInt()))
                .thenAnswer(call -> Optional.of(ref(call.getArgument(1), call.getArgument(2))));

        ExchangeOffer nothing = ExchangeOffer.fromLeaseData(Map.of());
        anna = nothing.withTerms(List.of(new SelectedItem("sword~a", 1)), 100, 0, "");
        bert = nothing.withTerms(List.of(new SelectedItem("wood", 5)), 0, 2, "").accepting(anna.offerId());
        anna = anna.accepting(bert.offerId());
    }

    @Test
    void bothGetWhatTheyAgreedOn() {
        assertThat(exchange.execute(WORLD, ANNA, anna, BERT, bert)).isEmpty();

        verify(chests).takeItem("chest-bert", "sword~a", 1);
        verify(inventory).give("anna", WORLD, "sword~a", 1);
        verify(chests).takeItem("chest-anna", "wood", 5);
        verify(inventory).give("bert", WORLD, "wood", 5);
        verify(characters).changeSilver("anna", -100);
        verify(characters).changeSilver("bert", 100);
    }

    @Test
    void nothingHappensIfAnItemIsGone() {
        when(chests.takeItem("chest-anna", "wood", 5)).thenReturn(Optional.empty());

        assertThat(exchange.execute(WORLD, ANNA, anna, BERT, bert)).isPresent();

        verify(inventory, never()).give(anyString(), any(), anyString(), anyInt());
        verify(chests).putItem("chest-bert", ref("sword~a", 1));
        verify(characters).changeSilver("anna", 100);
        verify(characters, never()).changeSilver("bert", 100);
    }

    @Test
    void anOfferThatWasNotAcceptedIsRefused() {
        ExchangeOffer cheaper = anna.withTerms(anna.selectedItems(), 1, 0, "").accepting(bert.offerId());

        assertThat(exchange.execute(WORLD, ANNA, cheaper, BERT, bert)).isPresent();

        verify(chests, never()).takeItem(anyString(), anyString(), anyInt());
        verify(characters, never()).changeSilver(anyString(), anyLong());
    }

    @Test
    void anItemThatDoesNotFitGoesIntoTheChestOfItsNewOwner() {
        when(inventory.give("anna", WORLD, "sword~a", 1)).thenReturn(false);

        assertThat(exchange.execute(WORLD, ANNA, anna, BERT, bert)).isEmpty();

        verify(chests).putItem("chest-anna", ref("sword~a", 1));
    }

    private void player(PlayerId id, String name) {
        RCharacter character = new RCharacter();
        character.setId(name);
        when(characters.findByRegionAndName("r1", name)).thenReturn(Optional.of(character));
        RUser user = new RUser();
        user.setId("user-" + name);
        when(users.getByUsername(id.getUserId())).thenReturn(Optional.of(user));
        when(chests.getOrCreateUserTransferChest("r1:w1", id))
                .thenReturn(WChest.builder().id("chest-" + name).build());
    }

    private static ItemRef ref(String itemId, int amount) {
        return ItemRef.builder().itemId(itemId).amount(amount).build();
    }
}
