package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

/** An item and the place where it lies. */
public record ItemPlaceRequest(
        @ToolParam(description = "Name of the item, see list_items")
        String item,

        int x,
        int y,
        int z) {}
