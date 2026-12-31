package de.mhus.nimbus.world.generator.weather;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.composer.biome.BiomeType;
import de.mhus.nimbus.world.shared.world.HexAudio;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.HexWeather;
import de.mhus.nimbus.world.shared.world.SAssetService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.EnumUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Weather and background sound of the biomes. The parameters ge_weather and ge_audio of a hex come first, then the
 * defaults of its biome type.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BiomeAmbienceService {

    private static final String WEATHER = "ge_weather";
    private static final String AUDIO = "ge_audio";

    private final WHexGridService hexGridService;
    private final HexSettingsService settingsService;
    private final SAssetService assetService;
    private final ObjectMapper objectMapper;

    /**
     * @param changed         positions 'q;r' that got a value
     * @param alreadySet      number of hexes that were kept
     * @param withoutDefault  number of hexes whose biome has none, or whose sound is missing in the region
     */
    public record Result(List<String> changed, int alreadySet, int withoutDefault) {}

    public Optional<HexWeather> findWeather(WHexGrid hex) {
        return find(hex, WEATHER, HexWeather.class);
    }

    public Optional<HexAudio> findAudio(WHexGrid hex) {
        return find(hex, AUDIO, HexAudio.class);
    }

    /** Give the hexes without weather in this epoch the one of their biome. */
    public Result generateWeather(List<WHexGrid> hexes, int epoch) {
        List<String> changed = new ArrayList<>();
        int alreadySet = 0;
        int withoutDefault = 0;
        for (WHexGrid hex : hexes) {
            Optional<HexWeather> weather = findWeather(hex);
            if (settingsService.findWeather(hex, epoch).isPresent()) {
                alreadySet++;
            } else if (weather.isEmpty()) {
                withoutDefault++;
            } else {
                settingsService.setWeather(hex, epoch, weather.get());
                changed.add(hex.getPosition());
            }
        }
        return new Result(changed, alreadySet, withoutDefault);
    }

    /** Give the hexes without background sound in this epoch the one of their biome. */
    public Result generateAudio(List<WHexGrid> hexes, int epoch) {
        List<String> changed = new ArrayList<>();
        int alreadySet = 0;
        int withoutDefault = 0;
        for (WHexGrid hex : hexes) {
            Optional<HexAudio> audio = findAudio(hex).filter(found -> isAvailable(hex.getWorldId(), found.path()));
            if (settingsService.findAudio(hex, epoch).isPresent()) {
                alreadySet++;
            } else if (audio.isEmpty()) {
                withoutDefault++;
            } else {
                settingsService.setAudio(hex, epoch, audio.get());
                changed.add(hex.getPosition());
            }
        }
        return new Result(changed, alreadySet, withoutDefault);
    }

    /** All hexes of a world that exist in an epoch. */
    public List<WHexGrid> findHexes(String worldId, int epoch) {
        return hexGridService.findByWorldId(worldId, epoch);
    }

    /** Whether a sound of the world or, with a prefix, of its region or a shared collection exists. */
    public boolean isAvailable(String worldId, String path) {
        return assetService.findByPath(WorldId.unchecked(worldId), path).isPresent();
    }

    private <T> Optional<T> find(WHexGrid hex, String key, Class<T> type) {
        Map<String, String> parameters = Objects.requireNonNullElse(hex.getParameters(), Map.of());
        String json = StringUtils.defaultIfBlank(
                parameters.get(key),
                Stream.of(parameters.get("biomeType"), parameters.get("biome"))
                        .filter(StringUtils::isNotBlank)
                        .findFirst()
                        .map(name -> EnumUtils.getEnumIgnoreCase(BiomeType.class, name))
                        .map(biome -> biome.getDefaultParameters().get(key))
                        .orElse(null));
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, type));
        } catch (JacksonException e) {
            log.warn("Hex {} of {} has an invalid {}: {}", hex.getPosition(), hex.getWorldId(), key, e.getMessage());
            return Optional.empty();
        }
    }
}
