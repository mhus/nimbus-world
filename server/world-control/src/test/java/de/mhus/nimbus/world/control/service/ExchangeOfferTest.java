package de.mhus.nimbus.world.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.mhus.nimbus.world.control.service.ExchangeOffer.SelectedItem;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ExchangeOfferTest {

    private static final ExchangeOffer NOTHING = ExchangeOffer.fromLeaseData(Map.of());

    @Test
    void newTermsHaveToBeAcceptedAgain() {
        ExchangeOffer seller = NOTHING.withTerms(List.of(new SelectedItem("sword~a", 1)), 100, 0, "");
        ExchangeOffer buyer = NOTHING.withTerms(List.of(), 0, 0, "").accepting(seller.offerId());
        assertThat(buyer.accepts(seller)).isTrue();

        ExchangeOffer cheaper = seller.withTerms(List.of(new SelectedItem("sword~a", 1)), 1, 0, "");

        assertThat(buyer.accepts(cheaper)).isFalse();
    }

    @Test
    void theSameTermsStayAccepted() {
        ExchangeOffer offer = NOTHING.withTerms(List.of(new SelectedItem("wood", 3)), 5, 0, "hi");
        ExchangeOffer partner = NOTHING.accepting(offer.offerId());

        ExchangeOffer again =
                offer.withTerms(List.of(new SelectedItem("wood", 1), new SelectedItem("wood", 2)), 5, 0, "please");

        assertThat(partner.accepts(again)).isTrue();
        assertThat(again.message()).isEqualTo("please");
    }

    @Test
    void theSameItemIsSummedUp() {
        ExchangeOffer offer =
                NOTHING.withTerms(List.of(new SelectedItem("wood", 3), new SelectedItem("wood", 4)), 0, 0, "");

        assertThat(offer.items()).isEqualTo(Map.of("wood", 7));
    }

    @Test
    void impossibleAmountsAreRefused() {
        assertThatThrownBy(() -> NOTHING.withTerms(List.of(new SelectedItem("wood", -3)), 0, 0, ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NOTHING.withTerms(
                        List.of(new SelectedItem("wood", Integer.MAX_VALUE), new SelectedItem("wood", 2)), 0, 0, ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NOTHING.withTerms(List.of(), -1, 0, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theLeaseKeepsTheOffer() {
        ExchangeOffer offer = NOTHING.withTerms(List.of(new SelectedItem("wood", 3)), 5, 6, "hi")
                .accepting("other");

        assertThat(ExchangeOffer.fromLeaseData(offer.toLeaseData())).isEqualTo(offer);
    }
}
