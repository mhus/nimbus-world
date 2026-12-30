package de.mhus.nimbus.world.generator.mcp.dto;

import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

public record ShapeRequest(
        @ToolParam(description = "Name from model_shapes, e.g. 'cube'")
        String shape,

        @ToolParam(description = "Block type, not needed for a cut", required = false)
        String block,

        @ToolParam(
                description =
                        "Parameters of the shape in world coordinates, e.g. {\"position\":{\"x\":1,\"y\":70,\"z\":5},\"width\":5,\"height\":3,\"depth\":5}, and those of the painter")
        Map<String, Object> parameters,

        @ToolParam(description = "Pattern or variation of the blocks, e.g. 'chessboard', 'rough'", required = false)
        String painter,

        @ToolParam(
                description = "true to remove the blocks of the model there, e.g. for doors and windows",
                required = false)
        Boolean cut,

        @ToolParam(
                description =
                        "Direction of all blocks in degrees: front or high side of stairs to +z for 0, +x for 90, -z for 180, -x for 270",
                required = false)
        Double yaw,

        @ToolParam(description = "Tilt in degrees, 180 for upside-down stairs", required = false)
        Double pitch,

        @ToolParam(description = "Lower side of slabs, 0-1, default 0", required = false)
        Double low,

        @ToolParam(description = "Upper side of slabs, 0-1, default 1", required = false)
        Double high) {}
