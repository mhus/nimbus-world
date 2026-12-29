package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record TextureImport(
        @ToolParam(description = "File relative to the folder")
        String file,

        @ToolParam(description = "Asset path, e.g. 'textures/block/oak_door_top.png'")
        String path) {}
