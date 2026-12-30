package de.mhus.nimbus.world.generator.mcp.dto;

import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

public record FlatOperationRequest(
        @ToolParam(description = "Name from flat_operations, e.g. 'islands'")
        String name,

        @ToolParam(description = "Values by parameter name, all as text", required = false)
        Map<String, String> parameters,

        @ToolParam(description = "Part of the flat, default: all of it", required = false)
        AreaRequest area,

        @ToolParam(
                description = "Blocks over which the heights and surface run out towards the border of the area, "
                        + "default 0: sharp border",
                required = false)
        Integer fade) {}
