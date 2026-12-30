package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.dto.TriggerPlaceRequest;
import de.mhus.nimbus.world.shared.world.LogicTriggerService;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Defeat;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Place;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Trigger;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Triggers: places that players enter and entities they defeat change states of the Logic Machine. */
@Component
@RequiredArgsConstructor
public class LogicTriggerTools implements McpToolBean {

    private static final String WORLD = "World, e.g. 'ymir:Mist'";

    private final LogicTriggerService triggerService;

    @Tool(
            name = "logic_trigger_save",
            description =
                    "Create or replace a trigger: states of the Logic Machine change when a player enters a place, or when players defeat an entity (give defeatEntity or defeatModel instead of place). Who is in the place already has to leave it and come back. The states need a default value first, see logic_state_define. Entities can only be defeated if they have the server parameter vital_health and the parameter gameMode of the hex contains E. Works after 10 seconds.")
    public Trigger save(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Unique name of the trigger") String name,
            @ToolParam(description = "Description", required = false) String description,
            @ToolParam(description = "Place to enter", required = false) TriggerPlaceRequest place,
            @ToolParam(description = "Name of the entity to defeat, or of a group from animals_find", required = false)
                    String defeatEntity,
            @ToolParam(description = "Model of the entities to defeat, e.g. 'wolf'", required = false)
                    String defeatModel,
            @ToolParam(
                            description =
                                    "Does nothing unless this is true, e.g. \"state.hunt.stage == 'hunt'\". States always with their package",
                            required = false)
                    String condition,
            @ToolParam(description = "Assignments, e.g. [\"state.hunt.count = state.hunt.count + 1\"]")
                    List<String> logic,
            @ToolParam(description = "Epochs, default all", required = false) List<Integer> epoches) {
        return triggerService.save(
                worldId,
                new Trigger(
                        name,
                        description,
                        place == null ? null : new Place(place.x(), place.y(), place.z(), place.radius()),
                        StringUtils.isAllBlank(defeatEntity, defeatModel)
                                ? null
                                : new Defeat(defeatEntity, defeatModel),
                        StringUtils.trimToNull(condition),
                        logic,
                        epoches));
    }

    @Tool(name = "logic_trigger_list", description = "List the triggers of a world.")
    public List<Trigger> list(@ToolParam(description = WORLD) String worldId) {
        return triggerService.list(worldId);
    }

    @Tool(name = "logic_trigger_delete", description = "Delete a trigger.")
    public Map<String, Object> delete(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Name of the trigger") String name) {
        triggerService.delete(worldId, name);
        return Map.of("deleted", name);
    }
}
