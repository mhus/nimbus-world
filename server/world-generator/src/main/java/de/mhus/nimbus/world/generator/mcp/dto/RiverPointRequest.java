package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record RiverPointRequest(
        int x,

        int z,

        @ToolParam(description = "Height of the water, default: fits to the ground", required = false)
        Integer level) {}
