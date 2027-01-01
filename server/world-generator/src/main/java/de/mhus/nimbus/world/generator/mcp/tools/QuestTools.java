package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.dto.QuestStageRequest;
import de.mhus.nimbus.world.shared.world.QuestService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Quests: what the players have to do while a state of the Logic Machine changes. */
@Component
@RequiredArgsConstructor
public class QuestTools implements McpToolBean {

    private static final String WORLD = "World, e.g. 'ymir:Mist'";

    private final QuestService questService;

    @Tool(
            name = "quest_save",
            description =
                    "Create or replace a quest: a state of the Logic Machine that runs through stages, and what the player has to do in each of them. Dialogs (effect setLogic), blocks (server info logic) items (server parameter collect_logic) and triggers (logic_trigger_save) change the state. Each instance has its own stage. Works at once.")
    public QuestService.Quest save(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Technical name, e.g. millerkey") String name,
            @ToolParam(description = "Title the players see") String title,
            @ToolParam(description = "Notes for the authors", required = false) String description,
            @ToolParam(description = "State as package.name, default <name>.stage", required = false) String state,
            @ToolParam(description = "In the order they are played. The first one is the stage before the start")
                    List<QuestStageRequest> stages) {
        return questService.save(
                worldId,
                new QuestService.Quest(
                        name,
                        title,
                        description,
                        state,
                        stages.stream().map(QuestTools::toStage).toList()));
    }

    private static QuestService.Stage toStage(QuestStageRequest stage) {
        List<QuestService.Marker> markers = stage.markers() == null
                ? null
                : stage.markers().stream()
                        .map(marker -> new QuestService.Marker(
                                marker.x(), marker.z(), marker.zone(), marker.label(), marker.title()))
                        .toList();
        return new QuestService.Stage(stage.value(), stage.target(), stage.finished(), markers);
    }

    @Tool(
            name = "quest_list",
            description =
                    "List the quests of a world. With the worldId of an instance, e.g. from player_list_active, with their current stage.")
    public List<QuestService.Progress> list(@ToolParam(description = "World or instance") String worldId) {
        return WorldId.unchecked(worldId).isInstance()
                ? questService.progress(worldId)
                : questService.list(worldId).stream()
                        .map(quest -> new QuestService.Progress(quest, null))
                        .toList();
    }

    @Tool(
            name = "quest_delete",
            description =
                    "Delete the definition of a quest. Its states and rules stay, remove them with logic_package_delete.")
    public Map<String, Object> delete(
            @ToolParam(description = WORLD) String worldId, @ToolParam(description = "Name of the quest") String name) {
        questService.delete(worldId, name);
        return Map.of("deleted", name);
    }
}
