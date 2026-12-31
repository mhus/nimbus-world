package de.mhus.nimbus.world.player.gameplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import de.mhus.nimbus.world.shared.world.WeatherEffect;
import org.junit.jupiter.api.Test;

class EffectProcessorWeatherTest {

    private static final double SECONDS = 10;

    private final EffectProcessor processor = new EffectProcessor();

    @Test
    void changesThirstAndStamina() {
        AdventureData normal = tick(WeatherEffect.NONE);
        AdventureData storm = tick(new WeatherEffect(null, 2.0, 0.5));

        assertThat(normal.getThirst()).isPositive();
        assertThat(storm.getThirst()).isCloseTo(normal.getThirst() * 2, within(0.001));
        assertThat(normal.getStamina()).isPositive();
        assertThat(storm.getStamina()).isCloseTo(normal.getStamina() / 2, within(0.001));
        assertThat(storm.getHealth()).isEqualTo(normal.getHealth());
    }

    private AdventureData tick(WeatherEffect weather) {
        AdventureData data = new AdventureData();
        data.initDefaults();
        data.getVital("stamina").setCurrent(0);
        data.setWeatherEffect(weather);
        processor.processTick(data, SECONDS, null, "ymir:Mist", "player");
        return data;
    }
}
