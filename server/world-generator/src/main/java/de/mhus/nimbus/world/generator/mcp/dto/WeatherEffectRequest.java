package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

/** Factors of the normal value, omitted ones are kept. */
public record WeatherEffectRequest(
        @ToolParam(description = "Walking speed without a roof, 0.2 to 2, e.g. 0.9 is 10 % slower", required = false)
        Double speed,

        @ToolParam(description = "How fast thirst rises, 0 to 10", required = false)
        Double thirst,

        @ToolParam(description = "How fast stamina recovers, 0 to 10", required = false)
        Double stamina) {}
