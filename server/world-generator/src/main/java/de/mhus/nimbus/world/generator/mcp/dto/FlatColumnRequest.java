package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record FlatColumnRequest(
        @ToolParam(description = "World X of the column, or the west side of a rectangle")
        int x,

        @ToolParam(description = "World Z of the column, or the south side of a rectangle")
        int z,

        @ToolParam(description = "Width of a rectangle, default 1", required = false)
        Integer sizeX,

        @ToolParam(description = "Depth of a rectangle, default 1", required = false)
        Integer sizeZ,

        @ToolParam(description = "Height of the surface, default: keep it", required = false)
        Integer level,

        @ToolParam(description = "Surface block, e.g. 'n:s', default: keep it", required = false)
        String block) {}
