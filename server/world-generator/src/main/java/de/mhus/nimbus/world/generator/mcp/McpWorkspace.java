package de.mhus.nimbus.world.generator.mcp;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Default values of one MCP session. They are used by every tool that has a
 * parameter of the same name and was called without it.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpWorkspace(String worldId, Integer epoch, String layerId, String layerName) {}
