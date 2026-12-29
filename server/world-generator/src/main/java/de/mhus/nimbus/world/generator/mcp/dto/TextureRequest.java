package de.mhus.nimbus.world.generator.mcp.dto;

import de.mhus.nimbus.generated.types.TransparencyMode;
import org.springframework.ai.tool.annotation.ToolParam;

public record TextureRequest(
        @ToolParam(description = "Asset path in the library, or with the prefix of another collection")
        String path,

        @ToolParam(description = "ALPHA_TEST for cut out textures, ALPHA_BLEND for tinted glass", required = false)
        TransparencyMode transparency,

        @ToolParam(description = "true for flat shapes that are seen from behind", required = false)
        Boolean twoSided,

        @ToolParam(required = false) Double opacity,

        @ToolParam(description = "Flat color shown instead of the texture, no tint", required = false)
        String color) {}
