package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspace;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Selects the defaults of the MCP session. Deliberately no McpToolBean: these
 * tools manage the workspace and must not get defaults from it.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WorkspaceTools {

    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "workspace_set",
            description =
                    "Set the defaults of this session. All tools then use them for omitted worldId, epoch, layerId, layerName and library; a passed value still wins. Setting worldId resets the others, library to the collection of the region; without worldId only the given values change.")
    public McpWorkspace setWorkspace(
            @ToolParam(description = "World or collection, e.g. 'ymir:Mist' or '@region:ymir'", required = false)
                    String worldId,
            @ToolParam(description = "Epoch number", required = false) Integer epoch,
            @ToolParam(description = "Layer name or layer ID", required = false) String layer,
            @ToolParam(description = "Collection for block types and textures, e.g. '@shared:mc'", required = false)
                    String library,
            ToolContext toolContext) {
        log.debug("MCP: Set workspace: worldId={}, epoch={}, layer={}, library={}", worldId, epoch, layer, library);
        return workspaceService.select(toolContext, worldId, epoch, layer, library);
    }

    @Tool(name = "workspace_get", description = "Get the defaults of this session set by workspace_set")
    public McpWorkspace getWorkspace(ToolContext toolContext) {
        return workspaceService
                .find(toolContext)
                .orElseThrow(() -> new McpToolException("No workspace selected, use workspace_set"));
    }
}
