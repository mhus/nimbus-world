package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record AudioImport(
        @ToolParam(description = "File relative to the folder, .ogg, .mp3 or .wav")
        String file,

        @ToolParam(description = "Asset path, e.g. 'audio/ambient/forest.ogg' or 'audio/music/town.mp3'")
        String path,

        @ToolParam(description = "What one hears", required = false)
        String description) {}
