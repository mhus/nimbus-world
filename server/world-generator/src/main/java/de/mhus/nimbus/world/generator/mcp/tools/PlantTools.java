package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.flat.PlantCleanupService;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Correct the generated plants of a world. */
@Component
@RequiredArgsConstructor
public class PlantTools implements McpToolBean {

    private final PlantCleanupService cleanupService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "plants_remove_afloat",
            description =
                    "Remove generated plants that stand on the surface of the sea or a lake instead of the ground. Players see it at once. Always use preview first, it counts them by name, and ask the user before removing them. All of it is one commit of each layer in the result: undo it with ground_undo and groundLayer. The whole world takes some minutes, a single hex is faster.")
    public List<PlantCleanupService.CleanupResult> removeAfloat(
            @ToolParam(description = "World, e.g. 'ymir:Mist'") String worldId,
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
                workspaceService.requireWorld(worldId).getId(),
                epoch == null ? 0 : epoch,
                new PlantCleanupService.Selection(
                        q == null ? null : new PlantCleanupService.Hex(q, r),
                        plants == null ? Set.of() : Set.copyOf(plants)),
                Boolean.TRUE.equals(preview));
    }
}
