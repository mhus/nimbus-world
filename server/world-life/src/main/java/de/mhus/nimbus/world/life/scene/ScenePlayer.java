package de.mhus.nimbus.world.life.scene;

import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.engine.EngineMapper;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.redis.EntityStateRedisService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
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

    private final SceneService sceneService;
    private final ScenePlanner planner;
    private final EntityStateRedisService entityStateRedisService;
    private final WWorldInstanceService worldInstanceService;
    private final WorldRedisMessagingService redisMessaging;
    private final EngineMapper engineMapper;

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

        long now = System.currentTimeMillis();
        List<ScenePart> parts = planner.plan(scene, present, world, epochOf(world), now);
        List<String> missing =
                actors.stream().filter(actor -> !present.containsKey(actor)).toList();
        if (!parts.isEmpty()) {
            redisMessaging.publish(
                    world.getId(),
                    ScenePartsMessage.CHANNEL,
                    engineMapper.writeValueAsString(new ScenePartsMessage(world.getId(), name, parts)));
        }
        double seconds = parts.isEmpty() ? 0 : (parts.getFirst().endsAt() - now) / 1000.0;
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
