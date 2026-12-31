package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpJobException;
import de.mhus.nimbus.world.generator.mcp.McpJobExecutor;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.shared.world.EpochService;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Epochs, the steps of the story of a world. */
@Component
@RequiredArgsConstructor
public class EpochTools implements McpToolBean {

    private static final String WORLD_ID = "World, e.g. 'ymir:Mist'";
    private static final String TITLE =
            "Shown big to the players when their instance goes to this epoch, empty for none";
    private static final String CREATE_JOB = EpochService.CREATE_JOB;

    private final EpochService epochService;
    private final McpWorkspaceService workspaceService;
    private final McpJobExecutor jobExecutor;

    /** @param copied what the new epoch has taken over */
    public record CreatedEpoch(WEpochMeta epoch, String copied) {}

    @Tool(
            name = "epoch_list",
            description =
                    "Epochs of a world in their order. An epoch is a step of the story that changes the world: other buildings, people, monsters. Every player instance is in one of them, zones of the world have the epoch of the main world.")
    public List<WEpochMeta> list(@ToolParam(description = WORLD_ID) String worldId) {
        return call(() -> epochService.list(world(worldId)));
    }

    @Tool(
            name = "epoch_create",
            description =
                    "Add the next epoch to a world. It starts with everything the epoch before has: layers, entities, items, hexes, rules. So finish the earlier epoch first. Then change the new one: layer_detach before editing terrain or plants, a new layer with epoches=[n] for buildings, epoches of entities. The story raises an instance with the effect epoch_switch of logic_rule_save.")
    public CreatedEpoch create(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Technical name, e.g. 'castle'") String name,
            @ToolParam(description = TITLE, required = false) String title,
            @ToolParam(description = "What is different now, for those who build it", required = false)
                    String description,
            @ToolParam(
                            description =
                                    "Status of the blocks in this epoch, e.g. 'winter', default as in the epoch before",
                            required = false)
                    String worldStatus,
            @ToolParam(description = "Epoch to go on from, default the last one", required = false)
                    Integer parentEpoch) {
        String world = world(worldId);
        WEpochMeta created = call(() -> epochService.define(world, name, title, description, worldStatus, parentEpoch));
        try {
            McpJobExecutor.JobExecutionResult result = McpJobExecutor.builder()
                    .worldId(world)
                    .executor(CREATE_JOB)
                    .title("Create epoch " + created.getEpoch() + " from " + created.getParentEpoch())
                    .parameter("sourceEpoch", String.valueOf(created.getParentEpoch()))
                    .parameter("newEpoch", String.valueOf(created.getEpoch()))
                    .build(jobExecutor)
                    .executeAndWait();
            if (result.status() != McpJobExecutor.ExecutionStatus.SUCCESS) {
                throw new McpToolException(notCopied(created, result.error()));
            }
            return new CreatedEpoch(created, result.result());
        } catch (McpJobException e) {
            throw new McpToolException(notCopied(created, e.getMessage()), e);
        }
    }

    private static String notCopied(WEpochMeta epoch, String reason) {
        return "Epoch " + epoch.getEpoch() + " is defined, but its content is not complete. Run the job " + CREATE_JOB
                + " again with sourceEpoch=" + epoch.getParentEpoch() + " and newEpoch=" + epoch.getEpoch() + ": "
                + reason;
    }

    @Tool(name = "epoch_describe", description = "Change title, description or world status of an epoch.")
    public WEpochMeta describe(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Number of the epoch") int epoch,
            @ToolParam(description = TITLE, required = false) String title,
            @ToolParam(description = "What is different in it, for those who build it", required = false)
                    String description,
            @ToolParam(description = "Status of the blocks in this epoch", required = false) String worldStatus) {
        return call(() -> epochService.describe(world(worldId), epoch, title, description, worldStatus));
    }

    @Tool(
            name = "epoch_switch",
            description =
                    "Take a player instance to an epoch at once, also back, to test it. Players in it see the change. The states of its quests stay as they are. Instances are listed by instance_list.")
    public Map<String, Object> switchEpoch(
            @ToolParam(description = "Instance with world, e.g. 'ymir:Mist::abc'") String instanceId,
            @ToolParam(description = "Number of the epoch") int epoch) {
        return Map.of(
                "instance",
                instanceId,
                "epoch",
                epoch,
                "switched",
                call(() -> epochService.switchTo(instanceId, epoch)));
    }

    private String world(String worldId) {
        WorldId world = workspaceService.requireWorld(worldId);
        return world.toMainWorld().getId();
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
    }
}
