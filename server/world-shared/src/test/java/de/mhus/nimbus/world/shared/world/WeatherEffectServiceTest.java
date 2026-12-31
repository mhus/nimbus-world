package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import de.mhus.nimbus.shared.types.WorldId;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WeatherEffectServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("ymir:Mist");

    @Mock
    private WWorldService worldService;

    private final WWorld world = WWorld.builder().worldId("ymir:Mist").build();
    private WeatherEffectService service;

    @BeforeEach
    void setUp() throws IOException {
        service = new WeatherEffectService(worldService, new ObjectMapper());
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        lenient().when(worldService.updateWorld(eq(WORLD), any())).thenAnswer(call -> {
            call.<Consumer<WWorld>>getArgument(1).accept(world);
            return Optional.of(world);
        });
    }

    @Test
    void hasDefaults() {
        WeatherEffects effects = service.find(WORLD);

        assertThat(effects.of("rain").speed()).isLessThan(1);
        assertThat(effects.of("heatwave").thirst()).isGreaterThan(1);
        assertThat(effects.of("heatwave").speed()).isEqualTo(1);
        assertThat(effects.of("clear")).isEqualTo(WeatherEffect.NONE);
    }

    @Test
    void aWorldReplacesSingleScenarios() {
        WeatherEffect slow = new WeatherEffect(0.5, null, null);

        WeatherEffects effects = service.change(WORLD, null, Map.of("fog", slow));

        assertThat(effects.of("fog")).isEqualTo(slow);
        assertThat(effects.of("rain").speed()).isLessThan(1);
        assertThat(world.getWeatherEffects().scenarios()).containsOnlyKeys("fog");
    }

    @Test
    void aWorldSwitchesThemOffAndKeepsThat() {
        service.change(WORLD, false, Map.of());
        assertThat(service.find(WORLD).of("rain")).isEqualTo(WeatherEffect.NONE);

        service.change(WORLD, null, Map.of("fog", new WeatherEffect(0.5, null, null)));
        assertThat(service.find(WORLD).enabled()).isFalse();

        assertThat(service.reset(WORLD).of("rain").speed()).isLessThan(1);
        assertThat(world.getWeatherEffects()).isNull();
    }

    @Test
    void refusesFactorsThatStopThePlayer() {
        assertThatThrownBy(() -> service.change(WORLD, null, Map.of("rain", new WeatherEffect(0.0, null, null))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("speed of rain");
        assertThat(world.getWeatherEffects()).isNull();
    }
}
