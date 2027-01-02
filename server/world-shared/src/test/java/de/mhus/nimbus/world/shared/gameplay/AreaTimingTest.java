package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AreaTimingTest {

    @Test
    void withoutAnArea_thereIsNoTiming() {
        assertThat(AreaTiming.of(null)).isEqualTo(AreaTiming.AT_ONCE);
        assertThat(timing(Map.of("area_delay", "3"))).isEqualTo(AreaTiming.AT_ONCE);
        assertThat(timing(Map.of("area_radius", "0", "area_duration", "3"))).isEqualTo(AreaTiming.AT_ONCE);
    }

    @Test
    void aSingleStrikeIsAnAreaThatDoesNotLast() {
        var timing = timing(Map.of("area_radius", "3", "area_delay", "2.5"));

        assertThat(timing).isEqualTo(new AreaTiming(2.5, 0, 0.5));
        assertThat(timing.strikes()).isEqualTo(1);
        assertThat(timing.isAvoidable(0)).isTrue();
        assertThat(AreaTiming.AT_ONCE.isAvoidable(0)).isFalse();
    }

    @Test
    void aLastingAreaStrikesAgainAndAgain() {
        var timing = timing(Map.of("area_radius", "3", "area_delay", "2", "area_duration", "5"));

        assertThat(timing.strikes()).isEqualTo(10);
        assertThat(timing.total()).isEqualTo(7);
    }

    @Test
    void theNumberOfStrikesIsLimited() {
        var timing =
                timing(Map.of("area_radius", "3", "area_delay", "-1", "area_duration", "1000", "area_interval", "0"));

        assertThat(timing).isEqualTo(new AreaTiming(0, 30, 0.25));
        assertThat(timing.strikes()).isEqualTo(120);
    }

    private static AreaTiming timing(Map<String, String> server) {
        return AreaTiming.of(WItem.builder().server(server).build());
    }
}
