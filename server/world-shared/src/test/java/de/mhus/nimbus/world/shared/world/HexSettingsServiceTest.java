package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.HashMap;
import java.util.List;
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
class HexSettingsServiceTest {

    private static final String WORLD = "ymir:Mist";
    private static final String RAIN = """
            {"base":"rain","scenarios":{"rain":{"weight":1.0,"duration":[60,120],"next":["clear"],
             "params":{"intensity":[20,60],"windStrength":0.3}},"clear":{"weight":0.5,"duration":[60,120]}},
             "seasonModifier":{"winter":{"rain":-0.2}}}""";

    @Mock
    private WHexGridService hexGridService;

    @Mock
    private WWorldService worldService;

    @Mock
    private WorldRedisMessagingService messagingService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HexSettingsService service;

    @BeforeEach
    void setUp() {
        service = new HexSettingsService(hexGridService, worldService, messagingService, objectMapper);
        lenient()
                .when(worldService.getEpochOrder(WORLD, 2))
                .thenReturn(List.of(
                        WEpochMeta.builder().epoch(2).build(),
                        WEpochMeta.builder().epoch(1).build(),
                        WEpochMeta.builder().epoch(0).build()));
    }

    @Test
    void takesTheWeatherOfTheClosestEpoch() {
        WHexGrid hex = hex(Map.of("w_0", "{\"base\":\"clear\"}", "w_1", RAIN));

        assertThat(service.findWeather(hex, 2)).map(HexWeather::base).contains("rain");
        assertThat(service.findWeather(hex, 0)).map(HexWeather::base).contains("clear");
        assertThat(service.findAudio(hex, 2)).isEmpty();
    }

    @Test
    void keepsRangesAndFixedValues() {
        HexWeather weather = service.findWeather(hex(Map.of("w_0", RAIN)), 0).orElseThrow();

        assertThat(weather.scenarios().get("rain").params())
                .containsEntry("intensity", new HexWeather.Range(20, 60))
                .containsEntry("windStrength", new HexWeather.Range(0.3, 0.3));
        String json = objectMapper.writeValueAsString(weather);
        assertThat(json).contains("\"intensity\":[20,60]").contains("\"windStrength\":0.3");
        assertThat(objectMapper.readValue(json, HexWeather.class)).isEqualTo(weather);
    }

    @Test
    void ignoresInvalidSettings() {
        assertThat(service.findWeather(hex(Map.of("w_0", "{broken")), 0)).isEmpty();
        assertThat(service.findWeather(hex(Map.of("w_0", "{}")), 0)).isEmpty();
    }

    @Test
    void technicalTitlesAreNotForPlayers() {
        WHexGrid hex = hex(Map.of());
        hex.getPublicData().setTitle("coast-ring-0 [0;-4]");
        assertThat(service.findTitle(hex)).isEmpty();
        hex.getPublicData().setTitle("Whispering Grove");
        assertThat(service.findTitle(hex)).contains("Whispering Grove");
    }

    @Test
    void changesOnlyItsOwnParameterAndTellsTheWorld() {
        WHexGrid hex = hex(Map.of("g_builder", "forest", "w_0", RAIN));
        when(hexGridService.updateById(eq("id"), any())).thenAnswer(call -> {
            call.<Consumer<WHexGrid>>getArgument(1).accept(hex);
            return Optional.of(hex);
        });

        service.setAudio(hex, 0, new HexAudio("r:audio/forest.ogg", true, 0.4));

        assertThat(hex.getParameters()).containsOnlyKeys("g_builder", "w_0", "a_0");
        assertThat(service.findAudio(hex, 0)).map(HexAudio::clientPath).contains("r:audio/forest.ogg?volume=0.4&loop");
        verify(messagingService).publish(WORLD, HexChangedMessage.CHANNEL, "{\"q\":-9,\"r\":1,\"setting\":\"AUDIO\"}");

        service.setAudio(hex, 0, null);
        assertThat(hex.getParameters()).containsOnlyKeys("g_builder", "w_0");
    }

    @Test
    void refusesWrongValues() {
        assertThatThrownBy(() -> new HexAudio("a.ogg", true, 1.5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HexWeather.Scenario(1.0, List.of(100, 50), null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HexWeather.Range(2, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static WHexGrid hex(Map<String, String> parameters) {
        return WHexGrid.builder()
                .id("id")
                .worldId(WORLD)
                .position("-9;1")
                .publicData(HexGrid.builder()
                        .position(TypeUtil.hexVector2(-9, 1))
                        .name("hex")
                        .build())
                .parameters(new HashMap<>(parameters))
                .build();
    }
}
