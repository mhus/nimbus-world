package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.fauna.AnimalCatalogService;
import de.mhus.nimbus.world.generator.fauna.AnimalPlacementService;
import de.mhus.nimbus.world.generator.fauna.FaunaGeneratorService;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.dto.AnimalRequest;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Animals of a world, of a whole biome or single ones. */
@Component
@RequiredArgsConstructor
public class AnimalTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String PREVIEW = "true to only calculate the result without a change";
    private static final String NAMES = "Names of animals or of whole groups, see animals_find";
    private static final String NO_DRAFT = " Not a draft: players see it at once, ask the user first.";

    private final AnimalCatalogService catalogService;
    private final AnimalPlacementService placementService;
    private final FaunaGeneratorService generatorService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "animals_list",
            description =
                    "List the animals of the biomes and all models of animals. 'lives' tells where: on land, in fresh water, in the sea or in the air.")
    public AnimalCatalogService.Catalog list(@ToolParam(description = WORLD_ID) String worldId) {
        return catalogService.list(world(worldId));
    }

    @Tool(
            name = "animals_find",
            description =
                    "List the herds with an animal in an area. The places are those where they start, they walk around from there. Other entities are in list_entities.")
    public List<AnimalPlacementService.HerdInfo> find(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "South west corner") int x,
            @ToolParam(description = "South west corner") int z,
            @ToolParam(description = "Max 256") int sizeX,
            @ToolParam(description = "Max 256") int sizeZ) {
        return placementService.find(world(worldId), new AnimalPlacementService.Area(x, z, sizeX, sizeZ));
    }

    @Tool(
            name = "animals_place",
            description =
                    "Put single animals or herds at chosen places. They stand on the ground and stay when the fauna of the hex is generated again. If one of them can not live at its place, none is created."
                            + NO_DRAFT)
    public AnimalPlacementService.HerdResult place(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Up to 100 animals") List<AnimalRequest> animals,
            @ToolParam(
                            description =
                                    "First epoch that gets them, the later ones as well if they have the same ground. Default 0",
                            required = false)
                    Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return placementService.place(
                world(worldId),
                epoch,
                animals.stream()
                        .map(animal -> new AnimalPlacementService.Placement(
                                animal.x(),
                                animal.z(),
                                animal.animal(),
                                animal.fauna(),
                                animal.model(),
                                animal.count() == null ? 1 : animal.count(),
                                animal.radius(),
                                animal.title()))
                        .toList(),
                Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "animals_move",
            description = "Move animals or herds and the place they walk around. They follow the height of the ground."
                    + NO_DRAFT)
    public AnimalPlacementService.HerdResult move(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = NAMES) List<String> names,
            @ToolParam(description = "Blocks to the east, negative to the west") int dx,
            @ToolParam(description = "Blocks to the north, negative to the south") int dz,
            @ToolParam(description = "Epoch of the ground, default 0", required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return placementService.move(world(worldId), epoch, names, dx, dz, Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "animals_remove",
            description =
                    "Remove animals or herds, with an epoch only from this one and the later ones. 'epoches' of the result tells where they stay, it is empty if they are gone for good. Can not be undone."
                            + NO_DRAFT)
    public AnimalPlacementService.HerdResult remove(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = NAMES) List<String> names,
            @ToolParam(description = "First epoch without them, default all epochs", required = false) Integer epoch,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return placementService.remove(world(worldId), epoch, names, Boolean.TRUE.equals(preview));
    }

    @Tool(
            name = "animals_generate",
            description =
                    "Generate the animals of the biome of a hex again. Uses the parameter gf_fauna of the hex, see get_hexgrid. Replaces the generated animals of this hex, those that were placed on purpose stay. The preview shows how many there would be, numbers and places are random each time. For another epoch than the first pass it: the new animals count for this epoch and the later ones that have the same ground and hex, the earlier ones keep theirs. 'epoches' of the result tells which. Can not be undone."
                            + NO_DRAFT)
    public FaunaGeneratorService.FaunaResult generate(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(
                            description = "First epoch that gets the new animals, default the first one of the ground",
                            required = false)
                    Integer epoch,
            @ToolParam(description = "Type of the fauna instead of gf_fauna, see animals_list", required = false)
                    String fauna,
            @ToolParam(description = PREVIEW, required = false) Boolean preview) {
        return generatorService.generateFauna(
                world(worldId), q, r, new FaunaGeneratorService.Variation(epoch, fauna), Boolean.TRUE.equals(preview));
    }

    private String world(String worldId) {
        return workspaceService.requireWorld(worldId).getId();
    }
}
