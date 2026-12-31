package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.flat.FlatEditService;
import de.mhus.nimbus.world.generator.flat.GroundDrawService;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.PngResultConverter;
import de.mhus.nimbus.world.generator.mcp.dto.ModelBlockRequest;
import de.mhus.nimbus.world.generator.mcp.dto.PathPointRequest;
import de.mhus.nimbus.world.generator.mcp.dto.PositionRequest;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import java.awt.image.BufferedImage;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Change the ground of a world and draw paths into it. */
@Component
@RequiredArgsConstructor
public class GroundTools implements McpToolBean {

    private static final int DEFAULT_WIDTH = 2;

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String LAYER = "GROUND layer, default: the base ground of the world";
    private static final String EPOCH = "Epoch of the draft";

    private final GroundEditService groundService;
    private final GroundDrawService drawService;
    private final McpWorkspaceService workspaceService;

    // The layer is not called layerName, because the workspace usually selects a MODEL layer for that

    @Tool(
            name = "path_draw",
            description =
                    "Draft a path that is embedded in the ground. Finds the route between the points itself: at most one block up or down per step, around buildings, plants and water. Editors see it at once, use draft_commit or draft_discard with the returned layer. A commit can be undone with ground_undo.")
    public GroundEditService.PathResult drawPath(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Start, end and optional places between them") List<PathPointRequest> points,
            @ToolParam(description = "Block type of the path, e.g. 'n:s'") String block,
            @ToolParam(
                            description =
                                    "Other block type for a border of one block on both sides, gives the path depth",
                            required = false)
                    String edge,
            @ToolParam(description = "Width without the border, default 2, max 9", required = false) Integer width,
            @ToolParam(description = LAYER, required = false) String groundLayer,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = "true to only calculate the result without showing a draft", required = false)
                    Boolean preview) {
        return groundService.drawPath(
                world(worldId),
                GroundEditService.PathRequest.builder()
                        .layer(groundLayer)
                        .epoch(epoch)
                        .points(points.stream()
                                .map(point -> new GroundEditService.PathPoint(point.x(), point.y(), point.z()))
                                .toList())
                        .width(width == null ? DEFAULT_WIDTH : width)
                        .block(block)
                        .edge(edge)
                        .preview(Boolean.TRUE.equals(preview))
                        .build());
    }

    @Tool(
            name = "ground_edit_blocks",
            description =
                    "Draft changes of single blocks of the ground, e.g. to level a site. Holes next to removed blocks are closed, since only the surface of the ground is stored. Editors see it at once, use draft_commit or draft_discard with the returned layer. A commit can be undone with ground_undo. A replaced block passes its server info on to the new one, infoKept tells how many did.")
    public GroundEditService.EditResult editBlocks(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Blocks to set or replace", required = false) List<ModelBlockRequest> set,
            @ToolParam(description = "Positions to clear", required = false) List<PositionRequest> remove,
            @ToolParam(description = LAYER, required = false) String groundLayer,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return groundService.editBlocks(
                world(worldId),
                groundLayer,
                epoch,
                set == null
                        ? List.of()
                        : set.stream().map(ModelTools::toPlacement).toList(),
                remove == null
                        ? List.of()
                        : remove.stream()
                                .map(position -> new BlockPosition(position.x(), position.y(), position.z()))
                                .toList());
    }

    @Tool(
            name = "ground_view",
            resultConverter = PngResultConverter.class,
            description =
                    "Show the ground of an area from above as an image, north at the top, with uncommitted changes and a grid of world coordinates every 50 blocks. Shows heights by shadows, surfaces and water, the ground of buildings is pale. Plants and buildings themselves are not shown.")
    public BufferedImage view(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "West side") int x,
            @ToolParam(description = "South side") int z,
            @ToolParam(description = "Size to the east, up to 640") int sizeX,
            @ToolParam(description = "Size to the north, up to 640") int sizeZ,
            @ToolParam(
                            description = "true to color the heights from green to red instead of the blocks",
                            required = false)
                    Boolean heights,
            @ToolParam(description = LAYER, required = false) String groundLayer,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return drawService.view(
                world(worldId),
                groundLayer,
                epoch,
                new FlatEditService.Area(x, z, sizeX, sizeZ),
                Boolean.TRUE.equals(heights));
    }

    @Tool(
            name = "ground_history",
            description =
                    "List the last commits of a GROUND layer with their area, latest first, also those made in the editor. They can be undone with ground_undo.")
    public GroundEditService.History listChanges(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER, required = false) String groundLayer,
            @ToolParam(description = "Epoch the ground belongs to", required = false) Integer epoch) {
        return groundService.listChanges(world(worldId), groundLayer, epoch);
    }

    @Tool(
            name = "ground_undo",
            description =
                    "Undo the latest commit of a GROUND layer, players see it too. It may be a commit made in the editor: check ground_history first. Drafts are dropped with draft_discard instead. Call it again to go further back. An undo itself cannot be undone.")
    public GroundEditService.UndoResult undo(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER, required = false) String groundLayer,
            @ToolParam(description = "Epoch the ground belongs to", required = false) Integer epoch,
            @ToolParam(
                            description =
                                    "Undo even if some of the blocks were changed elsewhere since, those changes are lost. Ask the user first",
                            required = false)
                    Boolean force) {
        return groundService.undo(world(worldId), groundLayer, epoch, Boolean.TRUE.equals(force));
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
