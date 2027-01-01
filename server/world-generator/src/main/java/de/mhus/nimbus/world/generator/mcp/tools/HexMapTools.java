package de.mhus.nimbus.world.generator.mcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.LocationService;
import de.mhus.nimbus.world.generator.map.HexMapService;
import de.mhus.nimbus.world.generator.map.HexMapWorkflow;
import de.mhus.nimbus.world.generator.mcp.McpJobExecutor;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.generator.mcp.PngResultConverter;
import de.mhus.nimbus.world.shared.workflow.WorkflowJobExecutor;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** The map players open: one drawn image per hex. */
@Component
@RequiredArgsConstructor
public class HexMapTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String EPOCH =
            "Epoch, default 0. The map counts for later epochs too unless they have their own";

    private final HexMapService mapService;
    private final McpJobExecutor jobExecutor;
    private final LocationService locationService;
    private final McpWorkspaceService workspaceService;

    /**
     * @param missing  number of hexes without a map
     * @param outdated maps that are older than their world
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MapStatus(int hexes, int missing, List<String> current, List<String> outdated) {}

    @Tool(
            name = "hex_map_generate",
            description =
                    "Draw the map of a hex from the blocks of the world and give it to the players: buildings, paths, rivers, forests, water and mountains. Call it after building in the hex is finished and committed, drafts are not drawn. Hide secrets first with model_hide_on_map. Look at it with hex_map_view.")
    public HexMapService.GeneratedMap generate(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return call(() -> mapService.generate(world(worldId), hex(q, r), epoch(epoch)));
    }

    @Tool(
            name = "hex_map_generate_world",
            description =
                    "Start the workflow that draws the missing and outdated maps of the whole world in the background. It takes many minutes for a big world and players see each map at once, so ask the user before. See the progress with hex_map_status. Returns the id of the job.")
    public Map<String, Object> generateWorld(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = EPOCH, required = false) Integer epoch,
            @ToolParam(
                            description = "true to draw the maps that are up to date as well, default false",
                            required = false)
                    Boolean all) {
        String jobId = McpJobExecutor.builder()
                .worldId(world(worldId).toBaseWorldId().getId())
                .executor(WorkflowJobExecutor.NAME)
                .type(HexMapWorkflow.NAME)
                // Other servers do not know the workflow
                .parameter("_location", locationService.getApplicationServiceName())
                .title("Draw the maps of the world")
                .parameter(HexMapWorkflow.EPOCH, String.valueOf(epoch(epoch)))
                .parameter(HexMapWorkflow.ALL, String.valueOf(Boolean.TRUE.equals(all)))
                .build(jobExecutor)
                .executeAsync();
        return Map.of("jobId", jobId);
    }

    @Tool(
            name = "hex_map_view",
            resultConverter = PngResultConverter.class,
            description =
                    "Draw the map of a hex as hex_map_generate would do it now, without changing what players see. North is at the top.")
    public BufferedImage view(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Hex q") int q,
            @ToolParam(description = "Hex r") int r,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return call(() -> mapService.draw(world(worldId), hex(q, r), epoch(epoch)));
    }

    @Tool(
            name = "hex_map_status",
            description =
                    "Which hexes have a map, and which maps are outdated because the world was changed since. Hexes without one show an old image or nothing.")
    public MapStatus status(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        List<HexMapService.MapState> states = mapService.findStates(world(worldId), epoch(epoch));
        List<HexMapService.MapState> maps =
                states.stream().filter(state -> state.path() != null).toList();
        return new MapStatus(states.size(), states.size() - maps.size(), names(maps, false), names(maps, true));
    }

    private static List<String> names(List<HexMapService.MapState> maps, boolean outdated) {
        return maps.stream()
                .filter(state -> state.outdated() == outdated)
                .map(HexMapService.MapState::hex)
                .sorted()
                .toList();
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
    }

    private static HexVector2 hex(int q, int r) {
        return HexVector2.builder().q(q).r(r).build();
    }

    private static int epoch(Integer epoch) {
        return Objects.requireNonNullElse(epoch, 0);
    }

    private WorldId world(String worldId) {
        return workspaceService.requireWorld(worldId);
    }
}
