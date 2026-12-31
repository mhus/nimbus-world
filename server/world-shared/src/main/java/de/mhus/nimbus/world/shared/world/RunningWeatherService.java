package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.world.shared.redis.WorldRedisService;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** The weather that is running in the hexes of a world instance, for players that enter a hex later. */
@Service
@RequiredArgsConstructor
public class RunningWeatherService {

    /** Client command that starts a scenario. */
    public static final String COMMAND = "startEnvironmentScript";

    /** Scenario that ends every other weather. */
    public static final String CLEAR = "clear";

    private static final String KEY = "weather:";

    private final WorldRedisService redisService;
    private final ObjectMapper objectMapper;

    /** @param args arguments of {@link #COMMAND}, the scenario and its parameters */
    private record Running(List<String> args) {}

    /** @param worldId full id of the world instance */
    public void put(String worldId, HexVector2 hex, List<String> args, Duration duration) {
        redisService.putValue(worldId, key(hex), objectMapper.writeValueAsString(new Running(args)), duration);
    }

    public Optional<List<String>> find(String worldId, HexVector2 hex) {
        return redisService
                .getValue(worldId, key(hex))
                .map(json -> objectMapper.readValue(json, Running.class).args());
    }

    public void remove(String worldId, HexVector2 hex) {
        redisService.deleteValue(worldId, key(hex));
    }

    private static String key(HexVector2 hex) {
        return KEY + hex.getQ() + ";" + hex.getR();
    }
}
