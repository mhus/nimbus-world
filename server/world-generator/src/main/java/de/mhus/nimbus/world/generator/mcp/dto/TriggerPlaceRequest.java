package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record TriggerPlaceRequest(
        @ToolParam(description = "Center of the place") double x,

        @ToolParam(
                description =
                        "Height, the radius is the limit above and below too, e.g. for a cave. Default: all heights",
                required = false)
        Double y,

        @ToolParam(description = "Center of the place") double z,

        @ToolParam(description = "Radius in blocks") double radius) {}
