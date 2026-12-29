package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record ModelBlockRequest(
        int x,
        int y,
        int z,
        String blockId,

        @ToolParam(description = "Direction in the world in degrees, for stairs, doors etc.", required = false)
        Double yaw,

        @ToolParam(description = "Tilt in degrees", required = false)
        Double pitch,

        @ToolParam(required = false) String group) {}
