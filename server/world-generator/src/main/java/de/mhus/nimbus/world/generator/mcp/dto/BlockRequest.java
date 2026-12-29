package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record BlockRequest(
        int x,
        int y,
        int z,
        String blockId,
        @ToolParam(required = false) String group) {}
