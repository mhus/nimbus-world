package de.mhus.nimbus.world.generator.mcp.dto;

import java.util.List;
import org.springframework.ai.tool.annotation.ToolParam;

/** Blocks of some types in a GROUND layer. */
public record BlockAreaRequest(
        @ToolParam(
                description = "GROUND layer, e.g. 'flora' for generated plants. Default is the ground",
                required = false)
        String layer,

        @ToolParam(description = "West side in world coordinates")
        int x,

        @ToolParam(description = "South side in world coordinates")
        int z,

        @ToolParam(description = "At most 256") int sizeX,

        @ToolParam(description = "At most 256") int sizeZ,

        @ToolParam(description = "Types of the blocks, e.g. ['r:mushroom_brown']")
        List<String> blocks) {}
