package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Effects of the weather on players. The defaults are in weather-effects.json, a world can replace the effect of single
 * scenarios or switch all of them off.
 */
@Service
public class WeatherEffectService {

    private static final String DEFAULTS = "weather-effects.json";
    private static final double MIN_SPEED = 0.2;
    private static final double MAX_SPEED = 2;
    private static final double MAX_FACTOR = 10;

    private final WWorldService worldService;
    private final Map<String, WeatherEffect> defaults;

    public WeatherEffectService(WWorldService worldService, ObjectMapper objectMapper) throws IOException {
        this.worldService = worldService;
        try (InputStream input = new ClassPathResource(DEFAULTS).getInputStream()) {
            this.defaults = objectMapper.readValue(input, new TypeReference<LinkedHashMap<String, WeatherEffect>>() {});
        }
    }

    /** Defaults with the changes of the world. */
    public WeatherEffects find(WorldId worldId) {
        WeatherEffects changes = worldService
                .getByWorldId(worldId)
                .map(WWorld::getWeatherEffects)
                .orElse(null);
        if (changes == null) {
            return new WeatherEffects(true, defaults);
        }
        Map<String, WeatherEffect> scenarios = new LinkedHashMap<>(defaults);
        scenarios.putAll(changes.scenarios());
        return new WeatherEffects(changes.enabled(), scenarios);
    }

    /**
     * Change the effects of a world. It counts from the next change of the weather.
     *
     * @param enabled   null to keep it
     * @param scenarios effects to replace, all others stay
     */
    public WeatherEffects change(WorldId worldId, Boolean enabled, Map<String, WeatherEffect> scenarios) {
        scenarios.forEach(WeatherEffectService::validate);
        update(worldId, current -> {
            Map<String, WeatherEffect> merged = new LinkedHashMap<>(current == null ? Map.of() : current.scenarios());
            merged.putAll(scenarios);
            return new WeatherEffects(enabled == null && current != null ? current.enabled() : enabled, merged);
        });
        return find(worldId);
    }

    /** Back to the defaults. */
    public WeatherEffects reset(WorldId worldId) {
        update(worldId, current -> null);
        return find(worldId);
    }

    private void update(WorldId worldId, UnaryOperator<WeatherEffects> change) {
        worldService
                .updateWorld(worldId, world -> world.setWeatherEffects(change.apply(world.getWeatherEffects())))
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
    }

    private static void validate(String scenario, WeatherEffect effect) {
        requireRange(scenario, "speed", effect.speed(), MIN_SPEED, MAX_SPEED);
        requireRange(scenario, "thirst", effect.thirst(), 0, MAX_FACTOR);
        requireRange(scenario, "stamina", effect.stamina(), 0, MAX_FACTOR);
    }

    private static void requireRange(String scenario, String name, double value, double min, double max) {
        if (!(value >= min && value <= max)) {
            throw new IllegalArgumentException(
                    "%s of %s must be from %s to %s: %s".formatted(name, scenario, min, max, value));
        }
    }
}
