package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.WeatherEffectRequest;
import de.mhus.nimbus.world.shared.world.WeatherEffect;
import de.mhus.nimbus.world.shared.world.WeatherEffectService;
import de.mhus.nimbus.world.shared.world.WeatherEffects;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** What the weather does to players: walking speed, thirst and stamina. */
@Component
@RequiredArgsConstructor
public class WeatherEffectTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";

    private final WeatherEffectService effectService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "weather_effects_get",
            description =
                    "What each weather does to players in this world, as factors of the normal value: speed (walking, not under a roof), thirst (how fast it rises) and stamina (how fast it recovers). Weather that is not listed has no effect.")
    public WeatherEffects get(@ToolParam(description = WORLD_ID) String worldId) {
        return effectService.find(world(worldId));
    }

    @Tool(
            name = "weather_effects_set",
            description =
                    "Change what the weather does to players in this world. Omitted values are kept. Counts from the next change of the weather, weather_now makes one.")
    public WeatherEffects set(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(
                            description =
                                    "Scenario to its factors, 1 is normal, e.g. {\"rain\": {\"speed\": 0.9, \"thirst\": 0.5}}",
                            required = false)
                    Map<String, WeatherEffectRequest> scenarios,
            @ToolParam(description = "false to switch off all effects, true to switch them on", required = false)
                    Boolean enabled,
            @ToolParam(description = "true to go back to the defaults first", required = false) Boolean reset) {
        if (scenarios == null && enabled == null && !Boolean.TRUE.equals(reset)) {
            throw new McpToolException("Nothing to change, give scenarios, enabled or reset");
        }
        WorldId world = world(worldId);
        WeatherEffects current = Boolean.TRUE.equals(reset) ? effectService.reset(world) : effectService.find(world);
        if (scenarios == null && enabled == null) {
            return current;
        }
        Map<String, WeatherEffect> changes = new LinkedHashMap<>();
        if (scenarios != null) {
            scenarios.forEach((name, request) ->
                    changes.put(name, merge(current.scenarios().getOrDefault(name, WeatherEffect.NONE), request)));
        }
        try {
            return effectService.change(world, enabled, changes);
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
    }

    private static WeatherEffect merge(WeatherEffect current, WeatherEffectRequest request) {
        return new WeatherEffect(
                Objects.requireNonNullElse(request.speed(), current.speed()),
                Objects.requireNonNullElse(request.thirst(), current.thirst()),
                Objects.requireNonNullElse(request.stamina(), current.stamina()));
    }

    private WorldId world(String worldId) {
        return workspaceService.requireWorld(worldId);
    }
}
