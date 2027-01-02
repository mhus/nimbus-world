package de.mhus.nimbus.world.player.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.HexAudio;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.HexWeather;
import de.mhus.nimbus.world.shared.world.RunningWeatherService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class HexAmbienceServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("ymir:Mist::i1");
    private static final HexVector2 VILLAGE = TypeUtil.hexVector2(0, 0);
    private static final HexVector2 FOREST = TypeUtil.hexVector2(1, 0);

    @Mock
    private HexSettingsService settingsService;

    @Mock
    private RunningWeatherService runningWeatherService;

    @Mock
    private PlayerWeatherService playerWeatherService;

    @Mock
    private ClientService clientService;

    @Mock
    private WorldRedisMessagingService messagingService;

    @Mock
    private SessionManager sessionManager;

    private final WHexGrid village = WHexGrid.builder().position("0;0").build();
    private final WHexGrid forest = WHexGrid.builder().position("1;0").build();
    private PlayerSession session;
    private HexAmbienceService service;

    @BeforeEach
    void setUp() {
        service = new HexAmbienceService(
                settingsService,
                runningWeatherService,
                playerWeatherService,
                clientService,
                messagingService,
                sessionManager,
                new ObjectMapper());
        session = new PlayerSession(null);
        session.setWorldId(WORLD);
        session.setHexGridSize(400);
        lenient().when(settingsService.findHex(any(), eq(VILLAGE), anyInt())).thenReturn(Optional.of(village));
        lenient().when(settingsService.findHex(any(), eq(FOREST), anyInt())).thenReturn(Optional.of(forest));
        lenient().when(settingsService.findTitle(any())).thenReturn(Optional.empty());
        lenient().when(settingsService.findAudio(any(), anyInt())).thenReturn(Optional.empty());
        lenient().when(settingsService.findWeather(any(), anyInt())).thenReturn(Optional.empty());
        lenient().when(runningWeatherService.find(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    void showsTheHexOnceWhenThePlayerEnters() {
        when(settingsService.findTitle(village)).thenReturn(Optional.of("Stoneveil"));
        when(settingsService.findAudio(eq(village), anyInt()))
                .thenReturn(Optional.of(new HexAudio("r:song.mp3", false, 0.5)));
        when(runningWeatherService.find(WORLD.getFullId(), VILLAGE))
                .thenReturn(Optional.of(List.of("rain", "intensity", "40")));

        moveTo(0);
        moveTo(5);

        verify(clientService).sendCommand(session, "notification", List.of("20", "null", "Stoneveil"));
        verify(clientService).sendCommand(session, "hexAmbientAudio", List.of("r:song.mp3?volume=0.5"));
        verify(playerWeatherService).startWeather(session, List.of("rain", "intensity", "40"));
        verifyNoMoreInteractions(clientService, playerWeatherService);
    }

    @Test
    void endsTheWeatherOfThePreviousEpoch() {
        session.setWeather("rain");

        moveTo(0);

        verify(playerWeatherService).startWeather(session, List.of("clear"));
    }

    @Test
    void endsSoundAndWeatherOfThePreviousHex() {
        when(settingsService.findAudio(eq(village), anyInt()))
                .thenReturn(Optional.of(new HexAudio("r:song.mp3", false, 0.5)));
        when(settingsService.findWeather(eq(village), anyInt()))
                .thenReturn(Optional.of(new HexWeather("rain", null, null, null, null, true)));
        moveTo(0);
        clearInvocations(clientService, playerWeatherService);

        moveTo(346);

        verify(clientService).sendCommand(session, "hexAmbientAudio", List.of(""));
        verify(playerWeatherService).startWeather(session, List.of("clear"));
        verifyNoMoreInteractions(clientService, playerWeatherService);
    }

    @Test
    void neighboursWithTheSameTitleAreOnePlace() {
        when(settingsService.findTitle(any())).thenReturn(Optional.of("Stoneveil"));

        moveTo(0);
        moveTo(346);

        verify(clientService).sendCommand(session, "notification", List.of("20", "null", "Stoneveil"));
    }

    @Test
    void sendsNothingWithoutSettings() {
        moveTo(0);
        moveTo(346);
        verifyNoInteractions(clientService, playerWeatherService);
    }

    @Test
    void editorsWorkWithoutAmbience() {
        session.setActor("EDITOR");
        moveTo(0);
        verifyNoInteractions(clientService, playerWeatherService, settingsService);
    }

    private void moveTo(double x) {
        session.setLastPosition(Vector3.builder().x(x).y(70).z(0).build());
        service.checkHex(session);
    }
}
