package de.mhus.nimbus.world.generator.mcp.dto;

import java.util.List;
import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

/** Omitted values are kept, a new scenario gets defaults. */
public record WeatherScenarioRequest(
        @ToolParam(description = "Chance compared to the other scenarios, e.g. 0.5", required = false)
        Double weight,

        @ToolParam(description = "Minimum and maximum in seconds, from 30 to 1800", required = false)
        List<Integer> duration,

        @ToolParam(description = "Scenarios that can follow. The base scenario always can", required = false)
        List<String> next,

        @ToolParam(
                description =
                        "Values for the script as [minimum, maximum], e.g. {\"intensity\": [20, 60], \"windStrength\": [0.1, 0.4], \"fogDensity\": [0, 0.3]}",
                required = false)
        Map<String, List<Double>> params) {}
