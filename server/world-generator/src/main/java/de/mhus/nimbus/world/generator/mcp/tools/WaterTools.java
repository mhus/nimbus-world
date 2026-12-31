package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.blocks.BridgeDrawService;
import de.mhus.nimbus.world.generator.flat.GroundDrawService;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.RiverPointRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Draws rivers, lakes, swamps and bridges into the world, without a flat. */
@Component
@RequiredArgsConstructor
public class WaterTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String GROUND_LAYER = "GROUND layer, default: the base ground of the world";
    private static final String EPOCH = "Epoch of the draft";
    private static final String PREVIEW = "true to only calculate the result without showing a draft";
    private static final String OPTIONS =
            "Other parameters of the operation with the same name in flat_operations, as texts, e.g. {\"seed\":\"12\",\"maxCut\":\"20\"}";
    private static final String DRAFT =
            " Editors see it at once, look at it with ground_view. The result names the drafted layers: the ground and those of plants that were moved or removed. Use draft_commit or draft_discard for each of them, a commit can be undone with ground_undo. 'replaced' counts the surfaces that are below the water now, e.g. a path that needs a bridge.";

    private final GroundDrawService drawService;
    private final BridgeDrawService bridgeService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "river_draw",
            description =
                    "Draft a river in the ground of the world, also across several hexes. Its water follows the ground downhill in small steps, never uphill, and joins lakes and the sea at their height. The ground of buildings stays."
                            + DRAFT)
    public GroundDrawService.DrawResult drawRiver(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Places from the source to the mouth, it swings to the sides between them")
                    List<RiverPointRequest> points,
            @ToolParam(description = "Width of the water, default 5", required = false) Integer width,
            @ToolParam(description = "Depth in the middle, default 3", required = false) Integer depth,
            @ToolParam(description = "How far it swings to the sides, default 12", required = false) Integer curves,
            @ToolParam(description = "Block below the water, default 'n:sa'", required = false) String bed,
            @ToolParam(description = "Block beside the water, default: the surface stays", required = false)
                    String bank,
            @ToolParam(description = OPTIONS, required = false) Map<String, String> options,
            @ToolParam(description = GROUND_LAYER, required = false) String groundLayer,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        Map<String, String> parameters = parameters(options);
        parameters.put(
                "points",
                points.stream()
                        .map(point -> point.x() + ";" + point.z() + (point.level() == null ? "" : ";" + point.level()))
                        .collect(Collectors.joining(" ")));
        put(parameters, "width", width);
        put(parameters, "depth", depth);
        put(parameters, "curves", curves);
        put(parameters, "bed", bed);
        put(parameters, "bank", bank);
        return draw(worldId, "river", parameters, groundLayer, epoch, preview);
    }

    @Tool(
            name = "lake_draw",
            description =
                    "Draft a lake in the ground of the world. The water stands just below its shore. The ground of buildings stays."
                            + DRAFT)
    public GroundDrawService.DrawResult drawLake(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Middle of the lake") int x,
            @ToolParam(description = "Middle of the lake") int z,
            @ToolParam(description = "Size from west to east, default 40", required = false) Integer sizeX,
            @ToolParam(description = "Size from south to north, default: sizeX", required = false) Integer sizeZ,
            @ToolParam(description = "Depth in the middle, default 5", required = false) Integer depth,
            @ToolParam(description = "Height of the water, default: fits to the ground around", required = false)
                    Integer level,
            @ToolParam(description = "Block below the water, default 'n:sa'", required = false) String bed,
            @ToolParam(description = "Block beside the water, default: the surface stays", required = false)
                    String bank,
            @ToolParam(description = OPTIONS, required = false) Map<String, String> options,
            @ToolParam(description = GROUND_LAYER, required = false) String groundLayer,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        Map<String, String> parameters = areaParameters(options, x, z, sizeX, sizeZ, level);
        put(parameters, "depth", depth);
        put(parameters, "bed", bed);
        put(parameters, "bank", bank);
        return draw(worldId, "lake", parameters, groundLayer, epoch, preview);
    }

    @Tool(
            name = "swamp_draw",
            description =
                    "Draft a swamp in the ground of the world: flat wet ground with shallow pools and hummocks. Existing water and the ground of buildings stay."
                            + DRAFT)
    public GroundDrawService.DrawResult drawSwamp(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Middle of the swamp") int x,
            @ToolParam(description = "Middle of the swamp") int z,
            @ToolParam(description = "Size from west to east, default 80", required = false) Integer sizeX,
            @ToolParam(description = "Size from south to north, default: sizeX", required = false) Integer sizeZ,
            @ToolParam(description = "Share of the pools, 0 to 0.9, default 0.4", required = false) Double water,
            @ToolParam(description = "Height of the water, default: fits to the ground", required = false)
                    Integer level,
            @ToolParam(description = "Block of the pools and the wet ground, default 'n:d'", required = false)
                    String mud,
            @ToolParam(description = OPTIONS, required = false) Map<String, String> options,
            @ToolParam(description = GROUND_LAYER, required = false) String groundLayer,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        Map<String, String> parameters = areaParameters(options, x, z, sizeX, sizeZ, level);
        put(parameters, "water", water);
        put(parameters, "mud", mud);
        return draw(worldId, "swamp", parameters, groundLayer, epoch, preview);
    }

    @Tool(
            name = "bridge_draw",
            description =
                    "Draft a bridge as a new model between two places on land, straight in any direction. It rises in a smooth arch over the water and what else is in between, with pillars down to the ground. Sees uncommitted rivers. Draw paths up to both ends with path_draw. Use draft_commit or draft_discard with the layer, model_undo after a commit.")
    public BridgeDrawService.BridgeResult drawBridge(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Name of a MODEL layer, e.g. 'structures'") String layerName,
            @ToolParam(description = "Name of the new model") String model,
            @ToolParam(description = "Start on land, some blocks away from the water") int fromX,
            @ToolParam(description = "Start on land") int fromZ,
            @ToolParam(description = "End on land") int toX,
            @ToolParam(description = "End on land") int toZ,
            @ToolParam(description = "Block of the deck, e.g. planks") String block,
            @ToolParam(description = "Block of the railings, default: none", required = false) String railing,
            @ToolParam(description = "Block of the pillars, default: block", required = false) String pillar,
            @ToolParam(description = "Width to walk on, 1 to 15, default 3", required = false) Integer width,
            @ToolParam(
                            description = "Space between the water and the deck in the middle, 0 to 20, default 2",
                            required = false)
                    Integer clearance,
            @ToolParam(description = "Blocks between the pillars, 0 for none, default 6", required = false)
                    Integer pillarSpacing,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return bridgeService.draw(
                world(worldId),
                BridgeDrawService.BridgeRequest.builder()
                        .layer(layerName)
                        .model(model)
                        .fromX(fromX)
                        .fromZ(fromZ)
                        .toX(toX)
                        .toZ(toZ)
                        .block(block)
                        .railing(railing)
                        .pillar(pillar)
                        .width(width)
                        .clearance(clearance)
                        .pillarSpacing(pillarSpacing)
                        .epoch(epoch)
                        .preview(Boolean.TRUE.equals(preview))
                        .build());
    }

    private GroundDrawService.DrawResult draw(
            String worldId,
            String operation,
            Map<String, String> parameters,
            String groundLayer,
            Integer epoch,
            Boolean preview) {
        return drawService.draw(
                world(worldId),
                new GroundDrawService.DrawRequest(
                        operation, parameters, groundLayer, epoch, Boolean.TRUE.equals(preview)));
    }

    private static Map<String, String> areaParameters(
            Map<String, String> options, int x, int z, Integer sizeX, Integer sizeZ, Integer level) {
        Map<String, String> parameters = parameters(options);
        parameters.put("center", x + ";" + z);
        put(parameters, "sizeX", sizeX);
        put(parameters, "sizeZ", sizeZ);
        put(parameters, "level", level);
        return parameters;
    }

    private static Map<String, String> parameters(Map<String, String> options) {
        return options == null ? new HashMap<>() : new HashMap<>(options);
    }

    private static void put(Map<String, String> parameters, String name, Object value) {
        if (value != null) {
            parameters.put(name, String.valueOf(value));
        }
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
