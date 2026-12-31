package de.mhus.nimbus.world.generator.mcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.WorldInfoSettingsDTOEnvironmentScriptsDTO;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.WeatherScenarioRequest;
import de.mhus.nimbus.world.generator.weather.BiomeAmbienceService;
import de.mhus.nimbus.world.shared.world.HexAudio;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.HexWeather;
import de.mhus.nimbus.world.shared.world.HexWeatherNowMessage;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** What players notice when they enter a hex: title, weather and background sound. */
@Component
@RequiredArgsConstructor
public class HexSettingsTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String EPOCH =
            "Epoch, default 0. A value counts for later epochs too unless they have their own";
    private static final int DEFAULT_NOW_SECONDS = 300;

    private final HexSettingsService settingsService;
    private final BiomeAmbienceService ambienceService;
    private final WWorldService worldService;
    private final McpWorkspaceService workspaceService;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Settings(
            String position,
            String title,
            String titleNote,
            String description,
            String biome,
            HexWeather weather,
            HexWeather biomeWeather,
            HexAudio audio,
            HexAudio biomeAudio) {}

    @Tool(
            name = "hex_settings_get",
            description =
                    "Title, weather and background sound of a hex. biomeWeather and biomeAudio are the defaults of its biome, they are only used after hex_weather_generate or hex_audio_generate.")
    public Settings get(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return settings(hex(worldId, q, r, epoch), epoch(epoch));
    }

    @Tool(
            name = "hex_detach",
            description =
                    "Let a hex go on separately from an epoch on: the epoch and those after it get a copy, the earlier ones stay as they are. Needed before a hex gets another title, description or generator parameters in a later epoch. Not needed for weather and background sound, those are kept per epoch anyway.")
    public Settings detach(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = "First epoch of the copy") int epoch) {
        String world = workspaceService.requireWorld(worldId).toBaseWorldId().getId();
        try {
            return settings(
                    settingsService.detach(world, HexVector2.builder().q(q).r(r).build(), epoch), epoch);
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
    }

    @Tool(
            name = "hex_title_set",
            description =
                    "Set the title players see when they enter the hex. Neighbours with the same title are one place, it is shown once. Titles that end with a position like '[0;4]' are technical ones of the generator and never shown. Players see it at once. It counts for all epochs that share the hex, use hex_detach first if it is only meant for later ones.")
    public Settings setTitle(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = "Title, e.g. 'Whispering Grove'") String title,
            @ToolParam(description = "Description of the area, omit to keep it", required = false) String description,
            @ToolParam(description = "Epoch to find the hex, default 0", required = false) Integer epoch) {
        if (StringUtils.isBlank(title)) {
            throw new McpToolException("title is required");
        }
        return settings(settingsService.setTitle(hex(worldId, q, r, epoch), title.trim(), description), epoch(epoch));
    }

    @Tool(
            name = "hex_weather_set",
            description =
                    "Change the weather of a hex. Starts from the weather of the hex, or from the default of its biome if it has none. Given scenarios are added or changed, all others stay. With mix the weather changes at random between some scenarios. Common scenarios: clear, cloudy, overcast, rain, snow, fog, wind, thunderstorm, blizzard, sandstorm, heatwave. Players see it at once.")
    public Settings setWeather(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(
                            description =
                                    "Share of the time per scenario, e.g. {\"thunderstorm\": 90, \"cloudy\": 10}. Replaces the scenarios, each may follow each. Combine it with scenarios for durations (default 120 to 600 seconds) and params, not with base, baseWeight, permanent or remove",
                            required = false)
                    Map<String, Double> mix,
            @ToolParam(description = "Scenario it starts with and falls back to", required = false) String base,
            @ToolParam(description = "true if the base scenario never changes, false to end that", required = false)
                    Boolean permanent,
            @ToolParam(description = "Additional weight of the base scenario", required = false) Double baseWeight,
            @ToolParam(description = "Scenarios to add or change by name", required = false)
                    Map<String, WeatherScenarioRequest> scenarios,
            @ToolParam(description = "Names of scenarios to remove", required = false) List<String> remove,
            @ToolParam(
                            description =
                                    "Season to scenario to a value added to its weight, e.g. {\"winter\": {\"snow\": 0.5}}. Replaces that season",
                            required = false)
                    Map<String, Map<String, Double>> seasonModifier,
            @ToolParam(
                            description =
                                    "Like seasonModifier for morning, day, evening and night, e.g. {\"morning\": {\"fog\": 0.3}}",
                            required = false)
                    Map<String, Map<String, Double>> daytimeModifier,
            @ToolParam(
                            description = "true to start from the default of the biome instead of the current weather",
                            required = false)
                    Boolean fromBiome,
            @ToolParam(
                            description = "true to remove the weather of this epoch, not with other changes",
                            required = false)
                    Boolean clear,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        WHexGrid hex = hex(worldId, q, r, epoch);
        if (Boolean.TRUE.equals(clear)) {
            return settings(settingsService.setWeather(hex, epoch(epoch), null), epoch(epoch));
        }
        Optional<HexWeather> start = Boolean.TRUE.equals(fromBiome)
                ? ambienceService.findWeather(hex)
                : settingsService.findWeather(hex, epoch(epoch)).or(() -> ambienceService.findWeather(hex));
        if (mix != null) {
            if (StringUtils.isNotBlank(base) || baseWeight != null || permanent != null || remove != null) {
                throw new McpToolException("mix cannot be combined with base, baseWeight, permanent or remove");
            }
            HexWeather mixed = mix(mix, start.map(HexWeather::scenarios).orElse(Map.of()), scenarios);
            HexWeather weather = new HexWeather(
                    mixed.base(), mixed.baseWeight(), mixed.scenarios(), seasonModifier, daytimeModifier, null);
            validate(worldId, weather);
            return settings(settingsService.setWeather(hex, epoch(epoch), weather), epoch(epoch));
        }
        if (start.isEmpty() && StringUtils.isBlank(base)) {
            throw new McpToolException("The hex has no weather and its biome has no default, base is required");
        }

        Map<String, HexWeather.Scenario> merged =
                new LinkedHashMap<>(start.map(HexWeather::scenarios).orElse(Map.of()));
        if (scenarios != null) {
            scenarios.forEach((name, request) ->
                    merged.merge(name, merge(null, request), (current, added) -> merge(current, request)));
        }
        if (remove != null) {
            remove.forEach(merged::remove);
        }
        HexWeather weather = new HexWeather(
                StringUtils.defaultIfBlank(base, start.map(HexWeather::base).orElse(null)),
                baseWeight != null
                        ? baseWeight
                        : start.map(HexWeather::baseWeight).orElse(null),
                without(merged, remove),
                modifiers(start.map(HexWeather::seasonModifier), seasonModifier, remove),
                modifiers(start.map(HexWeather::daytimeModifier), daytimeModifier, remove),
                permanent != null ? permanent : start.map(HexWeather::permanent).orElse(null));
        validate(worldId, weather);
        return settings(settingsService.setWeather(hex, epoch(epoch), weather), epoch(epoch));
    }

    @Tool(
            name = "hex_weather_generate",
            description =
                    "Give a hex, or all hexes of the world, the weather of their biome. Hexes that have weather keep it. Players see it at once, ask the user before the whole world.")
    public BiomeAmbienceService.Result generateWeather(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q, omit q and r for the whole world", required = false) Integer q,
            @ToolParam(description = "Hex r", required = false) Integer r,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return generate(worldId, q, r, epoch, ambienceService::generateWeather);
    }

    @Tool(
            name = "weather_now",
            description =
                    "Change the running weather of a hex to try it out. Nothing is stored, the simulation goes on afterwards. The hex needs weather, see hex_settings_get, and a player nearby.")
    public Map<String, Object> weatherNow(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = "Scenario, e.g. 'rain'") String scenario,
            @ToolParam(description = "Seconds until the simulation goes on, default 300", required = false)
                    Integer seconds,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        WHexGrid hex = hex(worldId, q, r, epoch);
        if (settingsService.findWeather(hex, epoch(epoch)).isEmpty()) {
            throw new McpToolException("The hex has no weather, use hex_weather_set or hex_weather_generate first");
        }
        requireKnown(worldId, List.of(scenario));
        int duration = Math.clamp(
                Objects.requireNonNullElse(seconds, DEFAULT_NOW_SECONDS),
                HexWeather.MIN_DURATION,
                HexWeather.MAX_DURATION);
        settingsService.startWeather(hex.getWorldId(), new HexWeatherNowMessage(q, r, scenario, duration));
        return Map.of("scenario", scenario, "seconds", duration);
    }

    @Tool(
            name = "hex_audio_set",
            description =
                    "Set the background sound of a hex: birds or wind in a loop, or a song that plays once when a player enters. It plays beside the sound of the weather. Neighbours with the same sound continue it. Use audio_import for new files. Players hear it at once.")
    public Settings setAudio(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(
                            description =
                                    "Asset with the prefix of its collection, e.g. 'r:audio/ambient/forest.ogg' for the region. Omit to remove the sound",
                            required = false)
                    String path,
            @ToolParam(description = "true to repeat it, default false: once per visit", required = false) Boolean loop,
            @ToolParam(description = "From 0 to 1, default 0.5", required = false) Double volume,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        WHexGrid hex = hex(worldId, q, r, epoch);
        HexAudio audio = null;
        if (StringUtils.isNotBlank(path)) {
            audio = new HexAudio(path.trim(), loop, Objects.requireNonNullElse(volume, 0.5));
            if (!ambienceService.isAvailable(hex.getWorldId(), audio.path())) {
                throw new McpToolException("Sound not found: " + audio.path() + ", import it with audio_import");
            }
        }
        return settings(settingsService.setAudio(hex, epoch(epoch), audio), epoch(epoch));
    }

    @Tool(
            name = "hex_audio_generate",
            description =
                    "Give a hex, or all hexes of the world, the background sound of their biome if the region has the file. Hexes that have a sound keep it. Players hear it at once, ask the user before the whole world.")
    public BiomeAmbienceService.Result generateAudio(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q, omit q and r for the whole world", required = false) Integer q,
            @ToolParam(description = "Hex r", required = false) Integer r,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return generate(worldId, q, r, epoch, ambienceService::generateAudio);
    }

    private BiomeAmbienceService.Result generate(
            String worldId,
            Integer q,
            Integer r,
            Integer epoch,
            BiFunction<List<WHexGrid>, Integer, BiomeAmbienceService.Result> generator) {
        if ((q == null) != (r == null)) {
            throw new McpToolException("Hex needs both q and r");
        }
        List<WHexGrid> hexes = q == null
                ? ambienceService.findHexes(world(worldId), epoch(epoch))
                : List.of(hex(worldId, q, r, epoch));
        return generator.apply(hexes, epoch(epoch));
    }

    /** Parameters stay as they are, durations only if they are given. */
    private static HexWeather mix(
            Map<String, Double> shares,
            Map<String, HexWeather.Scenario> current,
            Map<String, WeatherScenarioRequest> requests) {
        Map<String, WeatherScenarioRequest> given = requests == null ? Map.of() : requests;
        if (!shares.keySet().containsAll(given.keySet())) {
            throw new McpToolException("Scenarios without a share in mix: " + given.keySet());
        }
        Map<String, HexWeather.Scenario> details = new LinkedHashMap<>();
        shares.keySet().forEach(name -> {
            HexWeather.Scenario scenario = current.get(name);
            WeatherScenarioRequest request = given.get(name);
            Map<String, HexWeather.Range> params = scenario == null ? null : scenario.params();
            if (request != null) {
                params = merge(scenario, request).params();
            }
            details.put(
                    name,
                    new HexWeather.Scenario(
                            null,
                            request == null || request.duration() == null
                                    ? HexWeather.DEFAULT_MIX_DURATION
                                    : request.duration(),
                            null,
                            params));
        });
        return HexWeather.ofMix(shares, details);
    }

    private static HexWeather.Scenario merge(HexWeather.Scenario current, WeatherScenarioRequest request) {
        Map<String, HexWeather.Range> params = new LinkedHashMap<>(current == null ? Map.of() : current.params());
        if (request.params() != null) {
            request.params().forEach((name, range) -> params.put(name, HexWeather.Range.of(range)));
        }
        boolean isNew = current == null;
        return new HexWeather.Scenario(
                request.weight() != null || isNew ? request.weight() : current.weight(),
                request.duration() != null || isNew ? request.duration() : current.duration(),
                request.next() != null || isNew ? request.next() : current.next(),
                params);
    }

    /** Removed scenarios must not be the next ones of others. */
    private static Map<String, HexWeather.Scenario> without(
            Map<String, HexWeather.Scenario> scenarios, List<String> removed) {
        if (removed == null) {
            return scenarios;
        }
        Map<String, HexWeather.Scenario> result = new LinkedHashMap<>();
        scenarios.forEach((name, scenario) -> result.put(
                name,
                new HexWeather.Scenario(
                        scenario.weight(),
                        scenario.duration(),
                        scenario.next().stream()
                                .filter(next -> !removed.contains(next))
                                .toList(),
                        scenario.params())));
        return result;
    }

    private static Map<String, Map<String, Double>> modifiers(
            Optional<Map<String, Map<String, Double>>> current,
            Map<String, Map<String, Double>> changes,
            List<String> removed) {
        Map<String, Map<String, Double>> result = new LinkedHashMap<>();
        current.ifPresent(result::putAll);
        if (changes != null) {
            result.putAll(changes);
        }
        if (removed != null) {
            result.replaceAll((time, weights) -> {
                Map<String, Double> kept = new LinkedHashMap<>(weights);
                removed.forEach(kept::remove);
                return kept;
            });
        }
        return result;
    }

    private void validate(String worldId, HexWeather weather) {
        requireKnown(worldId, weather.scenarioNames());
        List<String> undefined = weather.scenarioNames().stream()
                .filter(name -> !weather.scenarios().containsKey(name))
                .filter(name -> !weather.permanent() || !name.equals(weather.base()))
                .toList();
        if (!undefined.isEmpty()) {
            throw new McpToolException("These scenarios are used but not defined in scenarios: " + undefined);
        }
    }

    /** The scripts of the scenarios are registered in the settings of the world. */
    private void requireKnown(String worldId, List<String> scenarios) {
        Set<String> known = worldService
                .getByWorldId(WorldId.unchecked(world(worldId)))
                .map(world -> world.getPublicData().getSettings())
                .map(settings -> settings.getEnvironmentScripts())
                .orElse(List.of())
                .stream()
                .map(WorldInfoSettingsDTOEnvironmentScriptsDTO::getName)
                .collect(Collectors.toSet());
        List<String> unknown =
                scenarios.stream().filter(name -> !known.contains(name)).toList();
        if (!unknown.isEmpty()) {
            throw new McpToolException("The world has no environment script for " + unknown + ", it knows "
                    + known.stream().sorted().toList());
        }
    }

    private Settings settings(WHexGrid hex, int epoch) {
        String title = hex.getPublicData().getTitle();
        boolean shown = settingsService.findTitle(hex).isPresent();
        Map<String, String> parameters = Objects.requireNonNullElse(hex.getParameters(), Map.of());
        return new Settings(
                hex.getPosition(),
                title,
                shown ? null : "Not shown to players, set one with hex_title_set",
                hex.getPublicData().getDescription(),
                StringUtils.defaultIfBlank(parameters.get("biomeType"), parameters.get("biome")),
                settingsService.findWeather(hex, epoch).orElse(null),
                ambienceService.findWeather(hex).orElse(null),
                settingsService.findAudio(hex, epoch).orElse(null),
                ambienceService.findAudio(hex).orElse(null));
    }

    private WHexGrid hex(String worldId, int q, int r, Integer epoch) {
        return settingsService
                .findHex(world(worldId), TypeUtil.hexVector2(q, r), epoch(epoch))
                .orElseThrow(() -> new McpToolException(
                        "Hex " + q + ";" + r + " does not exist in epoch " + epoch(epoch) + ", see list_hexgrids"));
    }

    private static int epoch(Integer epoch) {
        return Objects.requireNonNullElse(epoch, 0);
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
