package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record ModelBlockRequest(
        int x,
        int y,
        int z,
        String blockId,

        @ToolParam(
                description =
                        "Direction in the world in degrees: front or high side of stairs to +z for 0, +x for 90, -z for 180, -x for 270",
                required = false)
        Double yaw,

        @ToolParam(
                description = "Tilt in degrees, 180 for upside-down stairs, which also turns the direction by 180",
                required = false)
        Double pitch,

        @ToolParam(description = "Lower side of a slab or trapdoor, 0-1, default 0", required = false)
        Double low,

        @ToolParam(description = "Upper side of a slab or trapdoor, 0-1, default 1", required = false)
        Double high,

        @ToolParam(required = false) String group,

        @ToolParam(
                description =
                        "Do not take over the server info, title and other metadata of the block that is replaced, e.g. a teleport or a reward (default false)",
                required = false)
        Boolean dropInfo) {}
