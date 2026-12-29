package de.mhus.nimbus.world.generator.mcp;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Default values of one MCP session. They are used by every tool that has a
 * parameter of the same name and was called without it.
 *
 * @param library collection for block types and textures, by default that of the region
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpWorkspace(String worldId, Integer epoch, String layerId, String layerName, String library) {}
