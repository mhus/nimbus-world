package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record PathPointRequest(
        int x,

        @ToolParam(description = "Height of the surface block of the path, default: the ground", required = false)
        Integer y,

        int z) {}
