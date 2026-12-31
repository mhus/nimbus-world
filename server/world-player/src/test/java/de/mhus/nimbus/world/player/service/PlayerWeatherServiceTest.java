package de.mhus.nimbus.world.player.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WeatherEffect;
import de.mhus.nimbus.world.shared.world.WeatherEffectService;
import de.mhus.nimbus.world.shared.world.WeatherEffects;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PlayerWeatherServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("ymir:Mist::i1");
    private static final WeatherEffect SNOW = new WeatherEffect(0.8, null, 0.5);

    @Mock
    private WeatherEffectService effectService;

    @Mock
    private ClientService clientService;

    private final PlayerSession session = new PlayerSession(null);
    private PlayerWeatherService service;

    @BeforeEach
    void setUp() {
        service = new PlayerWeatherService(effectService, clientService);
        session.setWorldId(WORLD);
        when(effectService.find(WORLD)).thenReturn(new WeatherEffects(true, Map.of("snow", SNOW)));
    }

    @Test
    void theEffectLastsAsLongAsTheWeather() {
        service.startWeather(session, List.of("snow", "intensity", "40"));

        assertThat(session.getWeatherEffect()).isEqualTo(SNOW);
        verify(clientService).sendCommand(session, "startWeather", List.of("snow", "intensity", "40"));
        verify(clientService).sendCommand(session, "weatherSpeed", List.of("0.8"));

        service.startWeather(session, List.of("clear"));

        assertThat(session.getWeatherEffect()).isEqualTo(WeatherEffect.NONE);
        verify(clientService).sendCommand(session, "weatherSpeed", List.of("1.0"));
    }

    @Test
    void sendsTheSpeedOnlyWhenItChanges() {
        service.startWeather(session, List.of("clear"));
        verify(clientService).sendCommand(session, "startWeather", List.of("clear"));
        clearInvocations(clientService);

        service.startWeather(session, List.of("cloudy"));
        verify(clientService).sendCommand(session, "startWeather", List.of("cloudy"));
        verifyNoMoreInteractions(clientService);
    }
}
