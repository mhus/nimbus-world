package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.GroupRequest;
import de.mhus.nimbus.world.shared.layer.BlockGroupService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Handle blocks with the same group as one thing. */
@Component
@RequiredArgsConstructor
public class GroupTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String LAYER = "GROUND layer that is not the ground itself, e.g. 'flora'";
    private static final String EPOCH = "Epoch of the draft";
    private static final String PREVIEW = "true to only calculate the result without showing a draft";

    private final BlockGroupService groupService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "group_find",
            description =
                    "List the groups of blocks in an area of a layer. The blocks of one thing have the same group, e.g. all of a tree with its crown. Includes uncommitted blocks. For buildings use the model tools.")
    public List<BlockGroupService.GroupInfo> find(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String groundLayer,
            int x,
            int z,
            @ToolParam(description = "Default 1, max 128", required = false) Integer sizeX,
            @ToolParam(description = "Default 1, max 128", required = false) Integer sizeZ,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return groupService.find(
                world(worldId),
                groundLayer,
                epoch,
                new BlockGroupService.Area(x, z, sizeX == null ? 1 : sizeX, sizeZ == null ? 1 : sizeZ));
    }

    @Tool(
            name = "group_move",
            description =
                    "Draft to move groups of blocks, all blocks of a group keep their places to each other. Without dy they follow the height of the ground at the new place. Editors see it at once, use draft_commit or draft_discard with the returned layer. A commit can be undone with ground_undo.")
    public BlockGroupService.GroupResult move(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String groundLayer,
            List<GroupRequest> groups,
            @ToolParam(description = "Blocks to the east, negative to the west") int dx,
            @ToolParam(description = "Blocks to the north, negative to the south") int dz,
            @ToolParam(description = "Blocks up, default: follow the ground", required = false) Integer dy,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return groupService.move(
                world(worldId),
                groundLayer,
                epoch,
                toRefs(groups),
                new BlockGroupService.Offset(dx, dy, dz),
                Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "group_remove",
            description =
                    "Draft to remove groups of blocks, e.g. a tree. Editors see it at once, use draft_commit or draft_discard with the returned layer. A commit can be undone with ground_undo.")
    public BlockGroupService.GroupResult remove(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String groundLayer,
            List<GroupRequest> groups,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return groupService.remove(world(worldId), groundLayer, epoch, toRefs(groups), Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "group_commit",
            description =
                    "Write the drafts of single groups into the world for all players, all other drafts of the layer stay drafts. Works for placed, moved and removed groups. Can be undone with ground_undo. draft_commit writes the whole layer.")
    public BlockGroupService.GroupCommit commit(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String groundLayer,
            @ToolParam(description = "Names of the groups") List<String> groups,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return groupService.commit(world(worldId), groundLayer, epoch, groups);
    }

    private static List<BlockGroupService.GroupRef> toRefs(List<GroupRequest> groups) {
        return groups.stream()
                .map(group -> new BlockGroupService.GroupRef(group.group(), group.x(), group.z()))
                .toList();
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
