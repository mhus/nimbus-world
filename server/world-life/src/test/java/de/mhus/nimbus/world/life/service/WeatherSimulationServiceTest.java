package de.mhus.nimbus.world.life.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.life.model.ChunkCoordinate;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.EpochSwitchMessage;
import de.mhus.nimbus.world.shared.world.HexChangedMessage;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.HexWeather;
import de.mhus.nimbus.world.shared.world.HexWeatherNowMessage;
import de.mhus.nimbus.world.shared.world.RunningWeatherService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import de.mhus.nimbus.world.shared.world.WorldTimeService;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WeatherSimulationServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("ymir:Mist::i1");
    private static final String FULL_ID = WORLD.getFullId();
    private static final Set<ChunkCoordinate> CHUNKS = Set.of(new ChunkCoordinate(0, 0));
    private static final HexVector2 HEX = TypeUtil.hexVector2(0, 0);
    private static final HexWeather RAIN = permanent("rain");

    @Mock
    private MultiWorldChunkService chunkService;

    @Mock
    private SessionCommandService sessionCommandService;

    @Mock
    private HexSettingsService hexSettingsService;

    @Mock
    private RunningWeatherService runningWeatherService;

    @Mock
    private WWorldService worldService;

    @Mock
    private WWorldInstanceService instanceService;

    @Mock
    private WorldTimeService worldTimeService;

    @Mock
    private WorldRedisMessagingService messagingService;

    @Captor
    private ArgumentCaptor<BiConsumer<String, String>> handler;

    @Captor
    private ArgumentCaptor<List<String>> args;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WHexGrid hex = WHexGrid.builder().build();
    private WeatherSimulationService service;

    @BeforeEach
    void setUp() {
        service = new WeatherSimulationService(
                chunkService,
                sessionCommandService,
                hexSettingsService,
                runningWeatherService,
                worldService,
                instanceService,
                worldTimeService,
                messagingService,
                objectMapper);
        WWorld world = WWorld.builder()
                .publicData(WorldInfo.builder().hexGridSize(400).chunkSize(32).build())
                .build();
        lenient().when(worldService.getByWorldId(any(WorldId.class))).thenReturn(Optional.of(world));
        lenient()
                .when(instanceService.findByInstanceIdWithValidation(anyString()))
                .thenReturn(Optional.empty());
        lenient().when(chunkService.getActiveChunks(any())).thenReturn(CHUNKS);
        lenient().when(hexSettingsService.findHex(FULL_ID, HEX, 0)).thenReturn(Optional.of(hex));
    }

    @Test
    void sendsAndRemembersTheWeather() {
        start(RAIN);

        verifySent("rain", "intensity");
        verify(runningWeatherService)
                .put(FULL_ID, HEX, args.getValue(), Duration.ofSeconds(HexWeather.MAX_DURATION + 60L));
    }

    @Test
    void writesNumbersIndependentOfTheLocale() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            start(new HexWeather(
                    "fog",
                    null,
                    Map.of(
                            "fog",
                            new HexWeather.Scenario(
                                    1.0, null, null, Map.of("fogDensity", new HexWeather.Range(0.25, 0.25)))),
                    null,
                    null,
                    true));
        } finally {
            Locale.setDefault(before);
        }
        verifySent("fog", "fogDensity", "0.25");
    }

    @Test
    void usesChangedWeatherAtOnce() {
        start(RAIN);
        clearInvocations(sessionCommandService);
        when(hexSettingsService.findWeather(hex, 0)).thenReturn(Optional.of(permanent("snow")));

        change();
        service.weatherSimulationLoop();

        verifySent("snow");
    }

    @Test
    void clearsTheSkyWhenTheWeatherIsRemoved() {
        start(RAIN);
        clearInvocations(sessionCommandService);
        when(hexSettingsService.findWeather(hex, 0)).thenReturn(Optional.empty());

        change();
        service.weatherSimulationLoop();

        verifySent("clear");
        verify(runningWeatherService).remove(FULL_ID, HEX);
    }

    @Test
    void picksUpWeatherOfAnActiveHexThatHadNone() {
        when(hexSettingsService.findWeather(hex, 0)).thenReturn(Optional.empty());
        service.onChunksActivated(WORLD, CHUNKS);
        when(hexSettingsService.findWeather(hex, 0)).thenReturn(Optional.of(RAIN));

        change();
        service.weatherSimulationLoop();

        verifySent("rain");
    }

    @Test
    void anotherEpochHasItsOwnWeatherAlsoWhereNobodyIs() {
        start(RAIN);
        clearInvocations(sessionCommandService);
        // The player has gone to another hex
        when(chunkService.getActiveChunks(any())).thenReturn(Set.of(new ChunkCoordinate(100, 100)));

        send(EpochSwitchMessage.CHANNEL, new EpochSwitchMessage(1, WORLD.getId()));
        service.weatherSimulationLoop();

        verifySent("clear");
        verify(runningWeatherService).remove(FULL_ID, HEX);

        when(hexSettingsService.findHex(FULL_ID, HEX, 1)).thenReturn(Optional.of(hex));
        when(hexSettingsService.findWeather(hex, 1)).thenReturn(Optional.of(permanent("snow")));
        clearInvocations(sessionCommandService);
        service.onChunksActivated(WORLD, CHUNKS);
        service.weatherSimulationLoop();

        verifySent("snow");
    }

    @Test
    void startsAScenarioOnRequest() {
        start(RAIN);
        clearInvocations(sessionCommandService);

        send(HexWeatherNowMessage.CHANNEL, new HexWeatherNowMessage(0, 0, "thunderstorm", 60));
        service.weatherSimulationLoop();

        verifySent("thunderstorm");
    }

    @Test
    void forgetsTheWeatherWithoutPlayers() {
        start(RAIN);
        when(chunkService.getActiveChunks(any())).thenReturn(Set.of());
        clearInvocations(sessionCommandService);

        service.weatherSimulationLoop();
        change();

        verify(runningWeatherService).remove(FULL_ID, HEX);
        verify(sessionCommandService, never()).sendToHexGrid(any(), anyInt(), anyInt(), any(), anyList());
    }

    @Test
    void choosesTheScenariosOfAMixByTheirShare() {
        int runs = 1000;
        HexWeather mix = HexWeather.ofMix(Map.of("thunderstorm", 90.0, "cloudy", 10.0), Map.of());

        when(worldTimeService.getCurrentSeason(any())).thenReturn("summer");
        when(worldTimeService.getCurrentDaySection(any())).thenReturn("day");

        for (int i = 0; i < runs; i++) {
            when(chunkService.getActiveChunks(any())).thenReturn(CHUNKS);
            start(mix);
            // Without players the weather is forgotten and chosen again
            when(chunkService.getActiveChunks(any())).thenReturn(Set.of());
            service.weatherSimulationLoop();
        }

        verify(sessionCommandService, times(runs))
                .sendToHexGrid(eq(FULL_ID), eq(0), eq(0), eq("startWeather"), args.capture());
        long storms = args.getAllValues().stream()
                .filter(sent -> sent.getFirst().equals("thunderstorm"))
                .count();
        assertThat(storms).isBetween(850L, 950L);
    }

    private void start(HexWeather weather) {
        when(hexSettingsService.findWeather(hex, 0)).thenReturn(Optional.of(weather));
        service.onChunksActivated(WORLD, CHUNKS);
        service.weatherSimulationLoop();
    }

    private void change() {
        send(HexChangedMessage.CHANNEL, new HexChangedMessage(0, 0, HexChangedMessage.Setting.WEATHER));
    }

    private void send(String channel, Object message) {
        service.init();
        verify(messagingService).subscribeToAllWorlds(eq(channel), handler.capture());
        String world = WorldId.unchecked("ymir:Mist").getFullId();
        handler.getValue().accept("world:" + world + ":" + channel, objectMapper.writeValueAsString(message));
    }

    private void verifySent(String... expected) {
        verify(sessionCommandService).sendToHexGrid(eq(FULL_ID), eq(0), eq(0), eq("startWeather"), args.capture());
        assertThat(args.getValue()).startsWith(expected);
    }

    private static HexWeather permanent(String scenario) {
        return new HexWeather(
                scenario,
                null,
                Map.of(
                        scenario,
                        new HexWeather.Scenario(1.0, null, null, Map.of("intensity", new HexWeather.Range(20, 60)))),
                null,
                null,
                true);
    }
}
