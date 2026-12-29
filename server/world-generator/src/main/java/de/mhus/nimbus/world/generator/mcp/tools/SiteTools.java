package de.mhus.nimbus.world.generator.mcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.shared.session.ActivePlayerService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Where people are and what the ground looks like there. */
@Component
@RequiredArgsConstructor
public class SiteTools implements McpToolBean {

    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 200;

    private final ActivePlayerService activePlayerService;
    private final WWorldInstanceService instanceService;
    private final GroundSurveyService surveyService;
    private final McpWorkspaceService workspaceService;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InstanceInfo(
            String instance,
            String title,
            String creator,
            int epoch,
            boolean enabled,
            List<String> players,
            Instant lastAccess) {}

    @Tool(
            name = "player_list_active",
            description =
                    "List who is online in any world, players and editors, with instance, epoch and position. To work where someone is, pass worldId and epoch to workspace_set.")
    public Map<String, Object> listActivePlayers() {
        List<ActivePlayerService.ActivePlayer> players = activePlayerService.findActivePlayers();
        return Map.of("count", players.size(), "players", players);
    }

    @Tool(
            name = "instance_list",
            description =
                    "List the stored player instances of a world with their epoch, last used first. Editor instances ('e-<epoch>') are not stored, see player_list_active.")
    public Map<String, Object> listInstances(
            @ToolParam(description = "World, e.g. 'ymir:Mist'") String worldId,
            @ToolParam(description = "Only instances in this epoch", required = false) Integer epoch,
            @ToolParam(description = "Maximum rows, default 20, max 200", required = false) Integer limit) {
        List<InstanceInfo> instances = instanceService.findByWorldId(workspaceService.requireWorld(worldId)).stream()
                .filter(instance -> epoch == null || instance.getEpoch() == epoch)
                .sorted(Comparator.comparing(
                        WWorldInstance::getLastAccessTime, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(SiteTools::toInfo)
                .toList();
        int rows = limit == null ? DEFAULT_LIMIT : Math.clamp(limit, 1, MAX_LIMIT);
        return Map.of(
                "total",
                instances.size(),
                "instances",
                instances.stream().limit(rows).toList());
    }

    @Tool(
            name = "ground_survey",
            description =
                    "Measure the ground height of an area, e.g. the footprint of a building, and count water, trees or buildings in the way. A building stands on ground + 1. With searchRadius it also returns the best places nearby.")
    public GroundSurveyService.Survey surveyGround(
            @ToolParam(description = "World, e.g. 'ymir:Mist'") String worldId,
            @ToolParam(description = "Center of the area") int x,
            @ToolParam(description = "Center of the area") int z,
            @ToolParam(description = "Size of the area, default 1, max 64", required = false) Integer sizeX,
            @ToolParam(description = "Size of the area, default 1, max 64", required = false) Integer sizeZ,
            @ToolParam(
                            description = "Search for better places up to this distance, default 0, max 64",
                            required = false)
                    Integer searchRadius,
            @ToolParam(description = "Epoch, default 0", required = false) Integer epoch) {
        WorldId world = workspaceService.requireWorld(worldId);
        return surveyService.survey(
                world,
                epoch == null ? 0 : epoch,
                x,
                z,
                sizeX == null ? 1 : sizeX,
                sizeZ == null ? 1 : sizeZ,
                searchRadius == null ? 0 : searchRadius);
    }

    private static InstanceInfo toInfo(WWorldInstance instance) {
        return new InstanceInfo(
                instance.getInstanceId(),
                instance.getTitle(),
                instance.getCreator(),
                instance.getEpoch(),
                instance.isEnabled(),
                instance.getPlayers(),
                instance.getLastAccessTime());
    }
}
