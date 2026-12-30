package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record GroupRequest(
        String group,

        @ToolParam(description = "x of one of its blocks, e.g. of the foot from group_find")
        int x,

        @ToolParam(description = "z of the same block") int z) {}
