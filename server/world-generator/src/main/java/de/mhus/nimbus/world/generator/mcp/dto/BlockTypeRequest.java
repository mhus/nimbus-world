package de.mhus.nimbus.world.generator.mcp.dto;

import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.TextureKey;
import java.util.List;
import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

/** Omitted values of an existing block type are kept. */
public record BlockTypeRequest(
        @ToolParam(description = "Name without prefix") String name,

        @ToolParam(required = false) String title,

        @ToolParam(required = false) BlockTypeType type,

        @ToolParam(
                description =
                        "e.g. CUBE, CROSS for plants, STAIR, GLASS. FENCE, POST_WALL and PANE connect to their neighbors. Blueprints of plants need CYLINDER for wood and FROND for long leaves",
                required = false)
        Shape shape,

        @ToolParam(
                description =
                        "Textures by side: ALL, TOP, BOTTOM, SIDE, FRONT (+z), BACK (-z), LEFT (-x), RIGHT (+x). Replaces all textures",
                required = false)
        Map<TextureKey, TextureRequest> textures,

        @ToolParam(
                description =
                        "Part of the position it fills as [x1,y1,z1,x2,y2,z2] from 0 to 1, e.g. [0,0,0,1,0.0625,1] for a carpet. Blocks with their own offsets ignore it",
                required = false)
        List<Double> box,

        @ToolParam(
                description =
                        "Like box for an open door or window, seen from the same direction. It can be passed then. Makes the block type usable for openable_set",
                required = false)
        List<Double> openBox,

        @ToolParam(required = false) Boolean solid,

        @ToolParam(description = "Walk up without jumping", required = false)
        Boolean autoClimbable,

        @ToolParam(description = "Resistance when climbing up like a ladder, 0 for none", required = false)
        Double climbable,

        @ToolParam(description = "Glow from 0 to 1", required = false)
        Double light,

        @ToolParam(description = "e.g. '#ffcc88'", required = false)
        String lightColor,

        @ToolParam(description = "Lets it move in the wind", required = false)
        WindRequest wind,

        @ToolParam(
                description =
                        "What is different in another status by its name, e.g. 'empty' for a resource that was collected. Replaces the status as a whole, others are kept",
                required = false)
        Map<String, BlockStateRequest> states) {}
