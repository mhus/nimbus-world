package de.mhus.nimbus.world.generator.mcp.dto;

import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.TextureKey;
import java.util.List;
import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

/** Omitted values are like in the default status. */
public record BlockStateRequest(
        @ToolParam(required = false) Shape shape,

        @ToolParam(description = "Textures by side like those of the block type", required = false)
        Map<TextureKey, TextureRequest> textures,

        @ToolParam(description = "[x1,y1,z1,x2,y2,z2] from 0 to 1", required = false)
        List<Double> box,

        @ToolParam(required = false) Boolean solid) {}
