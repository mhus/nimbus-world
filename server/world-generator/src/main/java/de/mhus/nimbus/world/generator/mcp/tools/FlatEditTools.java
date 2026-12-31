package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.flat.FlatEditService;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.PngResultConverter;
import de.mhus.nimbus.world.generator.mcp.dto.AreaRequest;
import de.mhus.nimbus.world.generator.mcp.dto.FlatColumnRequest;
import de.mhus.nimbus.world.generator.mcp.dto.FlatOperationRequest;
import java.awt.image.BufferedImage;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Shape the ground of a whole hex before it gets into the world. */
@Component
@RequiredArgsConstructor
public class FlatEditTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String FLAT_ID = "Flat from flat_open, e.g. 'edit_0_5_0'";

    private final FlatEditService flatService;
    private final McpWorkspaceService workspaceService;

    public record OperationInfo(String name, String description, boolean wholeHex, List<FlatParameter> parameters) {}

    @Tool(
            name = "flat_open",
            description =
                    "Open the flat of a hex to shape its ground: a height and a surface block for each column. Continues with the flat if there is one, otherwise creates one with the ground the hex has in the world. Then use flat_apply, flat_view and flat_undo in any order until it looks right, and flat_export to put it into the world. It can be changed and exported again later.")
    public FlatEditService.FlatInfo open(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex column, see list_hexgrids") int q,
            @ToolParam(description = "Hex row, to the north") int r,
            @ToolParam(description = "GROUND layer, default: the base ground of the world", required = false)
                    String groundLayer,
            @ToolParam(description = "Epoch, default 0", required = false) Integer epoch,
            @ToolParam(
                            description =
                                    "true to replace what is in the flat by the ground of the world, e.g. after ground_undo. Can be taken back with flat_undo",
                            required = false)
                    Boolean reload) {
        return flatService.open(
                world(worldId), groundLayer, epoch == null ? 0 : epoch, q, r, Boolean.TRUE.equals(reload));
    }

    @Tool(
            name = "flat_set",
            description =
                    "Set the height and surface of single columns or rectangles of a flat, as one step for flat_undo. For details the operations are too coarse for. Columns of neighbors, paths and the ground of buildings are left out. If one of the entries is invalid, nothing is changed.")
    public FlatEditService.SetResult set(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "Later entries replace earlier ones") List<FlatColumnRequest> columns) {
        return flatService.set(
                world(worldId),
                flatId,
                columns.stream()
                        .map(column -> new FlatEditService.ColumnChange(
                                new FlatEditService.Area(
                                        column.x(),
                                        column.z(),
                                        column.sizeX() == null ? 1 : column.sizeX(),
                                        column.sizeZ() == null ? 1 : column.sizeZ()),
                                column.level(),
                                column.block()))
                        .toList());
    }

    @Tool(
            name = "flat_operations",
            description =
                    "List the operations for flat_apply with their parameters. The ones with wholeHex can not be limited to an area.")
    public List<OperationInfo> listOperations() {
        return flatService.getOperations().stream()
                .map(manipulator -> new OperationInfo(
                        manipulator.getName(),
                        manipulator.getDescription(),
                        manipulator.isWholeHex(),
                        manipulator.getParameters()))
                .toList();
    }

    @Tool(
            name = "flat_apply",
            description =
                    "Run operations on a flat one after the other, as one step for flat_undo. If one of them fails, nothing is changed. The world stays as it is until flat_export. The result contains the chosen seeds, pass one again to repeat a result.")
    public FlatEditService.ApplyResult apply(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "Operations in the order to run") List<FlatOperationRequest> operations) {
        return flatService.apply(
                world(worldId),
                flatId,
                operations.stream()
                        .map(operation -> new FlatEditService.Operation(
                                operation.name(),
                                operation.parameters(),
                                toArea(operation.area()),
                                operation.fade() == null ? 0 : operation.fade()))
                        .toList());
    }

    @Tool(
            name = "flat_view",
            resultConverter = PngResultConverter.class,
            description =
                    "Show a flat from above as an image, north at the top, with a grid of world coordinates every 50 blocks. The ground of the neighbors, protected paths and buildings and columns that are not shaped yet are pale.")
    public BufferedImage view(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "Part of the flat, default: all of it", required = false) AreaRequest area,
            @ToolParam(
                            description = "true to color the heights from green to red instead of the blocks",
                            required = false)
                    Boolean heights) {
        return flatService.draw(world(worldId), flatId, toArea(area), Boolean.TRUE.equals(heights));
    }

    @Tool(
            name = "flat_profile",
            description =
                    "Heights, surface blocks and water of a flat along a line, e.g. to check the slope of a shore or the transition to a neighbor. At most 200 columns, longer lines are sampled.")
    public List<FlatEditService.ProfileColumn> profile(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "World X of the start") int fromX,
            @ToolParam(description = "World Z of the start") int fromZ,
            @ToolParam(description = "World X of the end") int toX,
            @ToolParam(description = "World Z of the end") int toZ) {
        return flatService.profile(world(worldId), flatId, fromX, fromZ, toX, toZ);
    }

    @Tool(
            name = "flat_undo",
            description =
                    "Take back the latest steps of a flat. The world is not changed: use ground_undo to take back an export, also for the layers of its plants.")
    public FlatEditService.UndoResult undo(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "Number of steps, default 1", required = false) Integer steps) {
        return flatService.undo(world(worldId), flatId, steps == null ? 1 : steps);
    }

    @Tool(
            name = "flat_protect",
            description =
                    "Paths and the ground below buildings are kept: operations do not change them and flat_export does not replace them. flat_open and flat_export find new ones. Use the operation protect-blend after changes of the heights around them. Switch the protection off to change these columns like all others, e.g. for a new epoch with other paths; the next export then replaces them.")
    public FlatEditService.FlatInfo protect(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "false to change and replace them. Ask the user first") boolean enabled) {
        return flatService.setProtection(world(worldId), flatId, enabled);
    }

    @Tool(
            name = "flat_export",
            description =
                    "Write what a flat changes into the ground of the world, players see it at once. Untouched columns stay as they are. Replaces an earlier export of the same flat, but keeps the paths that were built since and the ground of buildings, see flat_protect. Generated plants and trees follow the ground, those that can not grow there any more are removed, e.g. plants of the sea on new land; see plants in the result. Can be undone with ground_undo, once for the ground and once for each layer in plants. Try it with preview first, it also returns blockers.")
    public FlatEditService.ExportResult export(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = FLAT_ID) String flatId,
            @ToolParam(description = "true to only count what would be changed", required = false) Boolean preview,
            @ToolParam(
                            description =
                                    "Write also if other epochs use the same layer, they are changed too. Ask the user first",
                            required = false)
                    Boolean sharedEpoches) {
        return flatService.export(
                world(worldId), flatId, Boolean.TRUE.equals(preview), Boolean.TRUE.equals(sharedEpoches));
    }

    private static FlatEditService.Area toArea(AreaRequest area) {
        return area == null ? null : new FlatEditService.Area(area.x(), area.z(), area.sizeX(), area.sizeZ());
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
