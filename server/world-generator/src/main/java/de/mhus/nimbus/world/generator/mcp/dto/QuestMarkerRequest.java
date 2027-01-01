package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record QuestMarkerRequest(
        @ToolParam(description = "World X") Integer x,
        @ToolParam(description = "World Z") Integer z,

        @ToolParam(description = "Zone the coordinates belong to, omit it for the main world", required = false)
        String zone,

        @ToolParam(
                description = "One or two characters like '1' or 'A', default is the number of the marker",
                required = false)
        String label,

        @ToolParam(description = "Name of the place, shown on the map", required = false)
        String title) {}
