package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class TradePriceCalculatorTest {

    private final WAnythingService anythingService = mock(WAnythingService.class);
    private final TradePriceCalculator prices = new TradePriceCalculator(anythingService, mock(WProgressService.class));
    private final WTrader trader = WTrader.builder().entityId("smith").build();

    @Test
    void aWornItemIsWorthLess() {
        when(anythingService.findByWorldIdAndCollectionAndName(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());

        long asNew = sell(1.0);

        assertThat(asNew).isGreaterThan(1);
        assertThat(sell(null)).isEqualTo(asNew);
        assertThat(sell(0.5)).isEqualTo(asNew / 2);
        assertThat(sell(0.0)).isEqualTo(1);
    }

    private long sell(Double condition) {
        WItem item = WItem.builder().basePrice(400.0).condition(condition).build();
        return prices.calculateSellPrice(item, trader, null, "r1:w1");
    }
}
