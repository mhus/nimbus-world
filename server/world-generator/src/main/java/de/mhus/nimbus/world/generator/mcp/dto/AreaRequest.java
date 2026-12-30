package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record AreaRequest(
        @ToolParam(description = "West side in world coordinates")
        int x,

        @ToolParam(description = "South side in world coordinates")
        int z,

        int sizeX,

        int sizeZ) {}
