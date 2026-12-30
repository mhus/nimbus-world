package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

/** Wood and leaves of a plant need the same stability to stay together. */
public record WindRequest(
        @ToolParam(description = "How much it flutters, from 0 to 1")
        double leafiness,

        @ToolParam(description = "From 0 for one that bends easily to 1 for a rigid one. 0.95 suits trees")
        double stability) {}
