package de.mhus.nimbus.world.life.scene;

import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.engine.EngineMapper;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.redis.EntityStateRedisService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.ScenePlayback;
import de.mhus.nimbus.world.shared.world.SceneService;
import de.mhus.nimbus.world.shared.world.SceneService.Scene;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Begins a scene. The entities can be simulated by other pods, they all get their parts. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ScenePlayer {

    /** Command of the client, the argument is a {@link SceneCamera}. */
    private static final String CMD_SCENE_CAMERA = "sceneCamera";

    private final SceneService sceneService;
    private final ScenePlanner planner;
    private final EntityStateRedisService entityStateRedisService;
    private final WWorldInstanceService worldInstanceService;
    private final WorldRedisMessagingService redisMessaging;
    private final EngineMapper engineMapper;
    private final SessionCommandService sessionCommandService;

    /**
     * @param worldId instance, with the zone if the scene belongs to one
     * @throws IllegalArgumentException if there is no such scene
     */
    public ScenePlayback play(String worldId, String name) {
        Scene scene = sceneService
                .find(worldId, name)
                .orElseThrow(() -> new IllegalArgumentException("Scene not found: " + name + " in " + worldId));
        WorldId world = WorldId.unchecked(worldId);
        Set<String> actors = namesOf(scene.steps().stream().map(SceneService.Step::actor));
        Map<String, Waypoint> present = new HashMap<>();
        namesOf(scene.steps().stream()
                        .flatMap(step -> Stream.of(step.actor(), step.lookAt()).filter(Objects::nonNull)))
                .forEach(entity -> {
                    Waypoint place = entityStateRedisService.getCurrentWaypoint(world.getId(), entity);
                    if (place != null) {
                        present.put(entity, place);
                    }
                });

        ScenePlanner.Plan plan = planner.plan(scene, present, world, epochOf(world), System.currentTimeMillis());
        List<ScenePart> parts = plan.parts();
        List<String> missing =
                actors.stream().filter(actor -> !present.containsKey(actor)).toList();
        // A scene can show a place only, but without its actors there is nothing to see
        boolean played = !parts.isEmpty() || actors.isEmpty();
        if (!parts.isEmpty()) {
            redisMessaging.publish(
                    world.getId(),
                    ScenePartsMessage.CHANNEL,
                    engineMapper.writeValueAsString(new ScenePartsMessage(world.getId(), name, parts)));
        }
        if (played && !plan.shots().isEmpty()) {
            SceneCamera camera = new SceneCamera(world.getId(), plan.shots(), Math.round(plan.seconds() * 1000));
            sessionCommandService.sendToWorld(
                    world.getId(), CMD_SCENE_CAMERA, List.of(engineMapper.writeValueAsString(camera)));
        }
        double seconds = played ? plan.seconds() : 0;
        log.info("World {}: Scene {} for {}s, missing: {}", worldId, name, seconds, missing);
        return new ScenePlayback(
                name, seconds, parts.stream().map(ScenePart::actor).toList(), missing);
    }

    private static Set<String> namesOf(Stream<String> names) {
        Set<String> found = new TreeSet<>();
        names.filter(Objects::nonNull).forEach(found::add);
        return found;
    }

    private int epochOf(WorldId worldId) {
        return worldInstanceService
                .findByInstanceIdWithValidation(worldId.getMainInstance().getId())
                .map(WWorldInstance::getEpoch)
                .orElse(0);
    }
}
