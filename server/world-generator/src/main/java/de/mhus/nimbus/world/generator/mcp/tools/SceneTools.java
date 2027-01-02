package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.dto.SceneStepRequest;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.world.ScenePlayback;
import de.mhus.nimbus.world.shared.world.SceneService;
import de.mhus.nimbus.world.shared.world.SceneService.Scene;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Scenes: entities walk, make gestures and speak for the players that are near. */
@Component
@RequiredArgsConstructor
public class SceneTools implements McpToolBean {

    private static final String WORLD = "World, e.g. 'ymir:Mist', or the zone the entities are in";

    private final SceneService sceneService;
    private final WorldClientService worldClientService;

    @Tool(
            name = "scene_save",
            description =
                    "Create or replace a scene: entities of the world play something, all players near them see the same. The effect play_scene of logic_rule_save starts it, e.g. when a quest gets to a stage. Entities play only where a player is near, so choose those the player stands at. Who is attacked leaves the scene. Nothing waits for a scene, a quest must not depend on it. Afterwards standing entities walk back to their place. Try it with scene_play.")
    public Scene save(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Unique name of the scene") String name,
            @ToolParam(description = "Description", required = false) String description,
            @ToolParam(description = "Steps, one after the other") List<SceneStepRequest> steps) {
        return sceneService.save(
                worldId,
                new Scene(
                        name,
                        description,
                        steps.stream().map(SceneStepRequest::toStep).toList()));
    }

    @Tool(name = "scene_list", description = "List the scenes of a world.")
    public List<Scene> list(@ToolParam(description = WORLD) String worldId) {
        return sceneService.list(worldId);
    }

    @Tool(name = "scene_delete", description = "Delete a scene.")
    public Map<String, Object> delete(
            @ToolParam(description = WORLD) String worldId, @ToolParam(description = "Name of the scene") String name) {
        sceneService.delete(worldId, name);
        return Map.of("deleted", name);
    }

    @Tool(
            name = "scene_play",
            description =
                    "Play a scene at once in an instance, to try it. A player has to be near the entities, those that are not there are listed as missing. Instances are listed by instance_list.")
    public ScenePlayback play(
            @ToolParam(description = "Instance with world, e.g. 'ymir:Mist::abc'") String instanceId,
            @ToolParam(description = "Name of the scene") String name) {
        if (WorldId.of(instanceId).filter(WorldId::isInstance).isEmpty()) {
            throw new McpToolException("Not an instance: " + instanceId);
        }
        if (sceneService.find(instanceId, name).isEmpty()) {
            throw new McpToolException("Scene not found: " + name);
        }
        return worldClientService.playScene(instanceId, name);
    }
}
