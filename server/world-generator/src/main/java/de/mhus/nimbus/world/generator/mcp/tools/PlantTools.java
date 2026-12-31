package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.flat.PlantCleanupService;
import de.mhus.nimbus.world.generator.flora.FloraGeneratorService;
import de.mhus.nimbus.world.generator.flora.PlantCatalogService;
import de.mhus.nimbus.world.generator.flora.PlantPlacementService;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.PlantRequest;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderException;
import de.mhus.nimbus.world.shared.layer.BlockGroupService;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Plants of a world, of a whole biome or single ones. */
@Component
@RequiredArgsConstructor
public class PlantTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";

    private final PlantCatalogService catalogService;
    private final PlantPlacementService placementService;
    private final FloraGeneratorService generatorService;
    private final PlantCleanupService cleanupService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "plants_list",
            description =
                    "List the plants of the biomes and the blueprints they are built from. 'grows' tells where: on land, in fresh water or in the sea.")
    public PlantCatalogService.Catalog list(@ToolParam(description = WORLD_ID) String worldId) {
        return catalogService.list(world(worldId));
    }

    @Tool(
            name = "plants_place",
            description =
                    "Draft single plants at chosen places, e.g. a palm. They are built from their blueprint and stand on the ground, no two trees look the same. If one of them can not grow at its place, nothing is drafted. Editors see it at once, use draft_commit or draft_discard with the returned layer. Use the returned groups with group_move and group_remove. They stay when the biome is generated again.")
    public BlockGroupService.GroupResult place(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Up to 200 plants") List<PlantRequest> plants,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch,
            @ToolParam(description = "true to only calculate the result without showing a draft", required = false)
                    Boolean preview) {
        return placementService.place(
                world(worldId),
                epoch,
                plants.stream()
                        .map(plant -> new PlantPlacementService.Planting(
                                plant.x(),
                                plant.z(),
                                plant.plant(),
                                plant.flora(),
                                plant.blueprint(),
                                plant.parameters()))
                        .toList(),
                Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "plants_generate",
            description =
                    "Generate the plants of the biome of a hex again. Uses the parameters gf_flora and gf_density of the hex, see get_hexgrid. Replaces the generated plants of this hex, those that were placed on purpose stay. Not a draft: players see it at once, ask the user first. The preview shows how many plants there would be, the places are random each time. Can be undone with ground_undo and groundLayer. For another epoch detach the layers 'ground' and 'flora' first, see layer_detach, else the plants of the other epochs change too.")
    public FloraGeneratorService.FloraResult generate(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = "Epoch whose layers are used, default: the original layers", required = false)
                    Integer epoch,
            @ToolParam(description = "Type of the flora instead of gf_flora", required = false) String flora,
            @ToolParam(description = "Density instead of gf_density, 0 removes the plants", required = false)
                    Double density,
            @ToolParam(description = "true to only count", required = false) Boolean preview)
            throws ModelBuilderException {
        return generatorService.generateFlora(
                world(worldId),
                q,
                r,
                new FloraGeneratorService.Variation(epoch, flora, density),
                Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "plants_remove_afloat",
            description =
                    "Remove generated plants that stand on the surface of the sea or a lake instead of the ground. Players see it at once. Always use preview first, it counts them by name, and ask the user before removing them. All of it is one commit of each layer in the result: undo it with ground_undo and groundLayer. The whole world takes some minutes, a single hex is faster.")
    public List<PlantCleanupService.CleanupResult> removeAfloat(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q, omit q and r for the whole world", required = false) Integer q,
            @ToolParam(description = "Hex r", required = false) Integer r,
            @ToolParam(
                            description = "Only plants with these names as in the preview, e.g. ['dune_shrub']",
                            required = false)
                    List<String> plants,
            @ToolParam(description = "Epoch, default 0", required = false) Integer epoch,
            @ToolParam(description = "true to only count them", required = false) Boolean preview) {
        if ((q == null) != (r == null)) {
            throw new IllegalArgumentException("Hex needs both q and r");
        }
        return cleanupService.removeAfloat(
                world(worldId),
                epoch == null ? 0 : epoch,
                new PlantCleanupService.Selection(
                        q == null ? null : new PlantCleanupService.Hex(q, r),
                        plants == null ? Set.of() : Set.copyOf(plants)),
                Boolean.TRUE.equals(preview));
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
