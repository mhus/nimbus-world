package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.blocks.ModelDrawService;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.ModelBlockRequest;
import de.mhus.nimbus.world.generator.mcp.dto.PositionRequest;
import de.mhus.nimbus.world.generator.mcp.dto.ShapeRequest;
import de.mhus.nimbus.world.shared.layer.ModelEditService;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPlacement;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.ModelEditService.VerticalExtent;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Buildings and other models in the MODEL layers of a world. */
@Component
@RequiredArgsConstructor
public class ModelTools implements McpToolBean {

    private static final int DEFAULT_LIMIT = 30;
    private static final int MAX_LIMIT = 200;

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String LAYER = "Name of a MODEL layer, e.g. 'structures'";
    private static final String MODEL = "Model name from model_list";
    private static final String ROTATION =
            "Steps of 90 degrees, 0-3, each turns +x to +z. Blocks such as stairs turn with the model";

    private final ModelEditService modelService;
    private final ModelDrawService drawService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "model_list",
            description =
                    "List the models (buildings) placed in a MODEL layer with position, rotation and prefab, without blocks.")
    public Map<String, Object> listModels(
            @ToolParam(description = WORLD_ID) String worldId, @ToolParam(description = LAYER) String layerName) {
        List<ModelEditService.ModelInfo> models = modelService.listModels(world(worldId), layerName);
        return Map.of("count", models.size(), "models", models);
    }

    @Tool(
            name = "prefab_search",
            description =
                    "Search the building templates in the region of the world. All filters are optional and combined. Lists the available kinds and styles if nothing matches.")
    public ModelEditService.PrefabListing searchPrefabs(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Part of name or title", required = false) String text,
            @ToolParam(description = "Kind, e.g. 'windmill', 'tavern'", required = false) String kind,
            @ToolParam(description = "Style, e.g. 'medieval'", required = false) String style,
            @ToolParam(description = "Maximum length of the longer side in blocks", required = false)
                    Integer maxFootprint,
            @ToolParam(description = "Maximum height in blocks", required = false) Integer maxHeight,
            @ToolParam(description = "Maximum rows, default 30, max 200", required = false) Integer limit) {
        int rows = limit == null ? DEFAULT_LIMIT : Math.clamp(limit, 1, MAX_LIMIT);
        return modelService.searchPrefabs(
                world(worldId), new ModelEditService.PrefabFilter(text, kind, style, maxFootprint, maxHeight), rows);
    }

    @Tool(
            name = "model_place",
            description =
                    "Draft a prefab in the world, without y on the highest ground below it. Editors see it at once, draft_commit makes it permanent, draft_discard drops it. x and z are the origin of the prefab, usually near its center. Check the result: openBlocks are gaps above the ground (use foundation), hiddenBlocks are cut off by a layer above, coveredBlocks replace other models, waterColumns are under water.")
    public ModelEditService.PlaceResult placeModel(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = "Prefab from prefab_search") String prefab,
            int x,
            @ToolParam(description = "Height of the origin, default: on the ground", required = false) Integer y,
            int z,
            @ToolParam(description = ROTATION, required = false) Integer rotation,
            @ToolParam(description = "Name of the new model, default: name of the prefab", required = false)
                    String name,
            @ToolParam(
                            description = "Block type that fills the gaps down to the ground, e.g. 'mc:cobblestone'",
                            required = false)
                    String foundation,
            @ToolParam(description = "true to only calculate the result without showing a draft", required = false)
                    Boolean preview,
            @ToolParam(description = "Epoch in which it has to be visible, also used for the ground", required = false)
                    Integer epoch) {
        return modelService.place(
                world(worldId),
                layerName,
                ModelEditService.PlaceRequest.builder()
                        .prefab(prefab)
                        .name(name)
                        .x(x)
                        .y(y)
                        .z(z)
                        .rotation(rotation == null ? 0 : rotation)
                        .epoch(epoch)
                        .foundation(foundation)
                        .preview(Boolean.TRUE.equals(preview))
                        .build());
    }

    @Tool(
            name = "model_create",
            description =
                    "Draft a new model from single blocks in world coordinates, e.g. a well or a wall. Look for a prefab with prefab_search first. Continue with model_edit_blocks. Editors see it at once, draft_commit makes it permanent, draft_discard drops it.")
    public ModelEditService.EditResult createModel(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = "Name of the new model") String name,
            @ToolParam(description = "First blocks, at least one") List<ModelBlockRequest> set,
            @ToolParam(description = "Epoch in which the draft is shown", required = false) Integer epoch) {
        return modelService.editBlocks(
                world(worldId),
                layerName,
                name,
                true,
                set.stream().map(ModelTools::toPlacement).toList(),
                List.of(),
                epoch);
    }

    @Tool(
            name = "model_shapes",
            description =
                    "List the shapes for model_draw with their parameters, and the painters. Pass position, the parameter transform and the player position are not available.")
    public ModelDrawService.Catalog listShapes() {
        return drawService.catalog();
    }

    @Tool(
            name = "model_draw",
            description =
                    "Draft geometric shapes in a model, e.g. walls, floors, arches or roofs. They are drawn in order, later ones cover earlier ones, with cut they remove blocks. Use one call for a whole building. Editors see it at once, draft_commit makes it permanent. At most 20000 blocks.")
    public ModelEditService.EditResult drawShapes(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = "Model name from model_list, or the name of the new model") String model,
            @ToolParam(description = "Shapes in the order they are drawn") List<ShapeRequest> shapes,
            @ToolParam(description = "true to start a new model, default false", required = false) Boolean create,
            @ToolParam(description = "Epoch in which the draft is shown", required = false) Integer epoch) {
        return drawService.draw(
                world(worldId),
                layerName,
                model,
                Boolean.TRUE.equals(create),
                shapes.stream().map(ModelTools::toShape).toList(),
                epoch);
    }

    @Tool(
            name = "model_move",
            description =
                    "Move a model to an absolute position and/or set its rotation. Omitted values stay as they are. Nothing remains at the old place.")
    public ModelEditService.ModelState moveModel(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = MODEL) String model,
            @ToolParam(required = false) Integer x,
            @ToolParam(required = false) Integer y,
            @ToolParam(required = false) Integer z,
            @ToolParam(description = ROTATION, required = false) Integer rotation) {
        return modelService.move(world(worldId), layerName, model, x, y, z, rotation);
    }

    @Tool(
            name = "model_rename",
            description =
                    "Rename a model or a draft, blocks stay as they are. For a committed model it can be undone with model_undo.")
    public Map<String, Object> renameModel(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = MODEL + " or draft_status") String model,
            @ToolParam(description = "New name, not used in the layer yet") String newName) {
        int drafted = modelService.rename(world(worldId), layerName, model, newName);
        return Map.of("renamed", model, "model", newName, "pendingBlocks", drafted);
    }

    @Tool(
            name = "model_hide_on_map",
            description =
                    "Keep a model off the map that players see, e.g. a cave or the place of a puzzle, or show it again. Counts for the next hex_map_generate of its hex.")
    public ModelEditService.ModelInfo hideModelOnMap(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = MODEL) String model,
            @ToolParam(description = "false to show it again, default true", required = false) Boolean hidden) {
        return modelService.setHiddenOnMap(world(worldId), layerName, model, !Boolean.FALSE.equals(hidden));
    }

    @Tool(name = "model_remove", description = "Remove a model and its blocks from the world. The prefab is kept.")
    public Map<String, Object> removeModel(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = MODEL) String model) {
        modelService.remove(world(worldId), layerName, model);
        return Map.of("removed", model);
    }

    @Tool(
            name = "model_edit_blocks",
            description =
                    "Draft changes of single blocks of a model or draft in world coordinates. Editors see them at once, draft_commit makes them permanent. The prefab itself is not changed. A replaced block passes its server info on to the new one, infoKept tells how many did.")
    public ModelEditService.EditResult editBlocks(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = MODEL) String model,
            @ToolParam(description = "Blocks to set or replace", required = false) List<ModelBlockRequest> set,
            @ToolParam(description = "Positions to clear", required = false) List<PositionRequest> remove,
            @ToolParam(description = "Epoch in which the draft is shown", required = false) Integer epoch) {
        return modelService.editBlocks(
                world(worldId),
                layerName,
                model,
                false,
                set == null
                        ? List.of()
                        : set.stream().map(ModelTools::toPlacement).toList(),
                remove == null
                        ? List.of()
                        : remove.stream()
                                .map(position -> new BlockPosition(position.x(), position.y(), position.z()))
                                .toList(),
                epoch);
    }

    @Tool(
            name = "model_history",
            description =
                    "List the last committed changes of the models in a layer, latest first. These can be undone with model_undo.")
    public Map<String, Object> listChanges(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = "Only changes of this model", required = false) String model) {
        List<ModelEditService.ChangeInfo> changes = modelService.listChanges(world(worldId), layerName, model);
        return Map.of("count", changes.size(), "changes", changes);
    }

    @Tool(
            name = "model_undo",
            description =
                    "Undo the latest committed change of a model, also a removal or a commit made in the editor. Drafts are dropped with draft_discard instead. Call it again to go further back. An undo itself cannot be undone.")
    public ModelEditService.UndoResult undo(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = LAYER) String layerName,
            @ToolParam(description = "Undo the latest change of this model, default: of the layer", required = false)
                    String model,
            @ToolParam(
                            description =
                                    "Undo even if the model was changed elsewhere since, that change is lost. Ask the user first",
                            required = false)
                    Boolean force) {
        return modelService.undo(world(worldId), layerName, model, Boolean.TRUE.equals(force));
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }

    static BlockPlacement toPlacement(ModelBlockRequest block) {
        return new BlockPlacement(
                new BlockPosition(block.x(), block.y(), block.z()),
                block.blockId(),
                block.pitch(),
                block.yaw(),
                block.group(),
                toExtent(block.low(), block.high()),
                Boolean.TRUE.equals(block.dropInfo()));
    }

    private static ModelDrawService.Shape toShape(ShapeRequest request) {
        return ModelDrawService.Shape.builder()
                .shape(request.shape())
                .block(request.block())
                .parameters(request.parameters())
                .painter(request.painter())
                .cut(Boolean.TRUE.equals(request.cut()))
                .yaw(request.yaw())
                .pitch(request.pitch())
                .extent(toExtent(request.low(), request.high()))
                .build();
    }

    private static VerticalExtent toExtent(Double low, Double high) {
        return low == null && high == null ? null : new VerticalExtent(low == null ? 0 : low, high == null ? 1 : high);
    }
}
