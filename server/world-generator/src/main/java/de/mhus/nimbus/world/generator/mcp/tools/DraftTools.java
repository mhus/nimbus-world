package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.shared.layer.EditDraftService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Commit or discard blocks that only editors see so far. */
@Component
@RequiredArgsConstructor
public class DraftTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String LAYER = "Layer name, e.g. 'structures'";
    private static final String EPOCH = "Epoch of the draft, default 0";

    private final EditDraftService draftService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "draft_status",
            description =
                    "List uncommitted blocks by layer and model. Editors see them as an overlay, players do not. Includes drafts made by people in the editor.")
    public Map<String, Object> listDrafts(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        List<EditDraftService.DraftInfo> drafts = draftService.list(world(worldId), epochOf(epoch));
        return Map.of("epoch", epochOf(epoch), "count", drafts.size(), "drafts", drafts);
    }

    @Tool(
            name = "draft_commit",
            description =
                    "Write all uncommitted blocks of a layer into it, so that players see them. This includes drafts made by people in the editor: check draft_status and commit only if the user asked for it. Can be undone with model_undo per model in MODEL layers and with ground_undo in GROUND layers.")
    public Map<String, Object> commit(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return Map.of("committed", draftService.commit(world(worldId), layerName, epochOf(epoch)));
    }

    @Tool(
            name = "draft_discard",
            description =
                    "Drop the uncommitted blocks of a model or of a whole layer, they cannot be restored. Without model this includes drafts made by people in the editor, ask the user first.")
    public Map<String, Object> discard(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = "Only the draft of this model, default: all of the layer", required = false)
                    String model,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return Map.of("discardedBlocks", draftService.discard(world(worldId), layerName, model, epochOf(epoch)));
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }

    private static int epochOf(Integer epoch) {
        return epoch == null ? 0 : epoch;
    }
}
