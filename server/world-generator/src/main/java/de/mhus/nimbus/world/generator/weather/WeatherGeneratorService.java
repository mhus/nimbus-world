package de.mhus.nimbus.world.generator.weather;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Generates the weather of single hexes in the generation of a world. */
@Service
@RequiredArgsConstructor
@Slf4j
public class WeatherGeneratorService {

    private final HexSettingsService settingsService;
    private final BiomeAmbienceService ambienceService;

    /**
     * Give a hex the weather of its biome, a weather that was set before stays.
     *
     * @return true if the hex got one
     */
    public boolean generateWeather(String worldId, int hexQ, int hexR, int epoch) {
        return settingsService
                .findHex(worldId, TypeUtil.hexVector2(hexQ, hexR), epoch)
                .map(hex -> !ambienceService
                        .generateWeather(List.of(hex), epoch)
                        .changed()
                        .isEmpty())
                .orElseGet(() -> {
                    log.warn("No hex grid for epoch {} at {},{} in world {}", epoch, hexQ, hexR, worldId);
                    return false;
                });
    }
}
