package de.mhus.nimbus.world.generator.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.generator.composer.biome.BiomeType;
import de.mhus.nimbus.world.shared.world.HexAudio;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.HexWeather;
import de.mhus.nimbus.world.shared.world.SAssetService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class BiomeAmbienceServiceTest {

    @Mock
    private WHexGridService hexGridService;

    @Mock
    private HexSettingsService settingsService;

    @Mock
    private SAssetService assetService;

    private BiomeAmbienceService service;

    @BeforeEach
    void setUp() {
        service = new BiomeAmbienceService(hexGridService, settingsService, assetService, new ObjectMapper());
    }

    @ParameterizedTest
    @EnumSource(BiomeType.class)
    void everyBiomeHasValidDefaults(BiomeType biome) {
        WHexGrid hex = hex(Map.of("biomeType", biome.name()));

        HexWeather weather = service.findWeather(hex).orElseThrow();
        assertThat(weather.scenarios()).containsKeys(weather.scenarioNames().toArray(String[]::new));
        assertThat(service.findAudio(hex)).isPresent();
    }

    @Test
    void parametersOfTheHexComeFirst() {
        WHexGrid hex = hex(Map.of("biome", "forest", "ge_weather", "{\"base\":\"fog\",\"permanent\":true}"));
        assertThat(service.findWeather(hex)).map(HexWeather::base).contains("fog");
        assertThat(service.findWeather(hex(Map.of()))).isEmpty();
    }

    @Test
    void onlyFillsHexesWithoutWeather() {
        WHexGrid dry = hex(Map.of("biomeType", "FOREST"));
        WHexGrid rainy = hex(Map.of("biomeType", "FOREST"));
        WHexGrid unknown = hex(Map.of());
        when(settingsService.findWeather(any(), eq(0)))
                .thenAnswer(call -> call.getArgument(0) == rainy
                        ? Optional.of(new HexWeather("rain", null, null, null, null, true))
                        : Optional.empty());

        var result = service.generateWeather(List.of(dry, rainy, unknown), 0);

        assertThat(result).isEqualTo(new BiomeAmbienceService.Result(List.of("1;1"), 1, 1));
        verify(settingsService).setWeather(eq(dry), eq(0), any(HexWeather.class));
    }

    @Test
    void doesNotSetASoundTheRegionDoesNotHave() {
        when(assetService.findByPath(any(), any())).thenReturn(Optional.empty());
        when(settingsService.findAudio(any(), eq(0))).thenReturn(Optional.empty());

        var result = service.generateAudio(List.of(hex(Map.of("biomeType", "FOREST"))), 0);

        assertThat(result.withoutDefault()).isEqualTo(1);
        verify(settingsService, never()).setAudio(any(), anyInt(), any(HexAudio.class));
    }

    private static WHexGrid hex(Map<String, String> parameters) {
        // hexes are compared by identity here, the entity compares its values
        return WHexGrid.builder()
                .worldId("ymir:Mist")
                .position("1;1")
                .parameters(new HashMap<>(parameters))
                .build();
    }
}
