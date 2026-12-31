package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HexWeatherTest {

    @Test
    void mixUsesTheSharesAsWeights() {
        HexWeather weather = HexWeather.ofMix(Map.of("thunderstorm", 90.0, "cloudy", 10.0), Map.of());

        assertThat(weather.base()).isEqualTo("thunderstorm");
        assertThat(weather.baseWeight()).isZero();
        assertThat(weather.scenarios().get("thunderstorm").weight()).isCloseTo(0.9, within(0.0001));
        assertThat(weather.scenarios().get("cloudy").weight()).isCloseTo(0.1, within(0.0001));
        assertThat(weather.scenarios().values())
                .allSatisfy(
                        scenario -> assertThat(scenario.next()).containsExactlyInAnyOrder("thunderstorm", "cloudy"));
    }

    @Test
    void mixKeepsTheShareOfTheTimeWithDifferentDurations() {
        HexWeather.Scenario shortRain =
                new HexWeather.Scenario(null, List.of(60, 60), null, Map.of("intensity", new HexWeather.Range(20, 70)));
        HexWeather.Scenario longClear = new HexWeather.Scenario(null, List.of(600, 600), null, null);

        HexWeather weather =
                HexWeather.ofMix(Map.of("rain", 50.0, "clear", 50.0), Map.of("rain", shortRain, "clear", longClear));

        HexWeather.Scenario rain = weather.scenarios().get("rain");
        assertThat(rain.weight() * 60)
                .isCloseTo(weather.scenarios().get("clear").weight() * 600, within(0.0001));
        assertThat(rain.params()).containsKey("intensity");
    }

    @Test
    void mixNeedsShares() {
        assertThatThrownBy(() -> HexWeather.ofMix(Map.of(), Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HexWeather.ofMix(Map.of("rain", 0.0), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
