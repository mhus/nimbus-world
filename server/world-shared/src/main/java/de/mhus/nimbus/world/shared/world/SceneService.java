package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Scenes of a world: entities play something for the players that are there, they walk, make gestures and speak. A scene
 * is only a script, world-life plays it. It belongs to the base world and is played in an instance.
 */
@Service
@RequiredArgsConstructor
public class SceneService {

    private static final String COLLECTION = "scenes";
    private static final int MAX_STEPS = 100;
    private static final double MAX_SECONDS = 60;
    private static final double MAX_SPEED = 10;

    private final WAnythingService anythingService;
    private final WEntityService entityService;

    public enum Action {
        /** Go to a place. */
        WALK,
        /** Look at another actor or in a direction. */
        TURN,
        /** Show a pose for some time. */
        POSE,
        /** Speak, a bubble above the actor. Does not keep it from walking or from a pose. */
        SAY,
        /** Nothing happens for some time. */
        WAIT,
        /**
         * Show the scene from a place instead of the eyes of the player, until the next one of these steps. Without a
         * place the player looks with the own eyes again. The steps after it do not wait for it.
         */
        CAMERA
    }

    /** @param steps one after the other, see {@link Step#together()} */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Scene(String name, String description, List<Step> steps) {}

    /**
     * @param actor    name of an entity, not used by WAIT and CAMERA
     * @param to       WALK: where to. CAMERA: where it is, with the height
     * @param speed    WALK: blocks per second, null for the usual speed of the pose
     * @param pose     POSE: which one. WALK: how, null for WALK
     * @param seconds  how long, null for a time that fits. WALK takes the time it needs. CAMERA: time to glide to the
     *                 place, null to be there at once
     * @param text     SAY: may have several languages
     * @param lookAt   TURN: name of another entity. CAMERA: entity it follows with its look
     * @param yaw      TURN, CAMERA: direction in degrees if there is no lookAt: 0 north, 90 east, 180 south, 270 west
     * @param pitch    CAMERA: degrees downwards if there is no lookAt, null for straight ahead
     * @param together begins at the same time as the step before, otherwise when all before it are done
     */
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Step(
            String actor,
            Action action,
            Place to,
            Double speed,
            ENTITY_POSES pose,
            Double seconds,
            String text,
            String lookAt,
            Double yaw,
            Double pitch,
            Boolean together) {

        public boolean isTogether() {
            return Boolean.TRUE.equals(together);
        }
    }

    /** @param y null for the height of the ground */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Place(double x, Double y, double z) {}

    /**
     * Create or replace a scene.
     *
     * @throws IllegalArgumentException if it could not be played
     */
    public Scene save(String worldId, Scene scene) {
        WorldId world = baseWorld(worldId);
        if (StringUtils.isBlank(scene.name())) {
            throw new IllegalArgumentException("A scene needs a name");
        }
        if (scene.steps() == null || scene.steps().isEmpty() || scene.steps().size() > MAX_STEPS) {
            throw new IllegalArgumentException("A scene has 1 to " + MAX_STEPS + " steps");
        }
        for (int i = 0; i < scene.steps().size(); i++) {
            try {
                validate(world, scene.steps().get(i));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Step " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        anythingService.put(world.getId(), COLLECTION, scene.name(), scene.name(), scene.description(), "scene", scene);
        return scene;
    }

    public void delete(String worldId, String name) {
        String baseWorldId = baseWorld(worldId).getId();
        if (!anythingService.exists(baseWorldId, COLLECTION, name)) {
            throw new IllegalArgumentException("Scene not found: " + name);
        }
        anythingService.deleteByWorldIdAndCollectionAndName(baseWorldId, COLLECTION, name);
    }

    public List<Scene> list(String worldId) {
        return anythingService
                .findByWorldIdAndCollectionAndEnabled(baseWorld(worldId).getId(), COLLECTION, true)
                .stream()
                .map(entity -> entity.getDataAs(Scene.class).orElse(null))
                .filter(Objects::nonNull)
                .toList();
    }

    public Optional<Scene> find(String worldId, String name) {
        return anythingService
                .findByWorldIdAndCollectionAndName(baseWorld(worldId).getId(), COLLECTION, name)
                .filter(WAnything::isEnabled)
                .flatMap(entity -> entity.getDataAs(Scene.class));
    }

    private void validate(WorldId world, Step step) {
        if (step.action() == null) {
            throw new IllegalArgumentException("An action is missing");
        }
        if (step.seconds() != null && (step.seconds() <= 0 || step.seconds() > MAX_SECONDS)) {
            throw new IllegalArgumentException("Seconds are more than 0 and at most " + MAX_SECONDS);
        }
        if (step.action() == Action.WAIT) {
            require(step.seconds() != null, "WAIT needs seconds");
            return;
        }
        if (step.action() == Action.CAMERA) {
            validateCamera(world, step);
            return;
        }
        requireEntity(world, step.actor());
        switch (step.action()) {
            case WALK -> {
                require(step.to() != null, "WALK needs a place to go to");
                require(
                        step.speed() == null || step.speed() > 0 && step.speed() <= MAX_SPEED,
                        "The speed is more than 0 and at most " + MAX_SPEED);
            }
            case TURN -> {
                require(
                        StringUtils.isNotBlank(step.lookAt()) != (step.yaw() != null),
                        "TURN needs either lookAt or yaw");
                if (StringUtils.isNotBlank(step.lookAt())) {
                    requireEntity(world, step.lookAt());
                }
            }
            case POSE -> require(step.pose() != null, "POSE needs a pose");
            case SAY -> require(StringUtils.isNotBlank(step.text()), "SAY needs a text");
            default -> throw new IllegalArgumentException("Unknown action " + step.action());
        }
    }

    private void validateCamera(WorldId world, Step step) {
        require(StringUtils.isBlank(step.actor()), "CAMERA has no actor, use lookAt");
        boolean hasView = StringUtils.isNotBlank(step.lookAt()) || step.yaw() != null;
        if (step.to() == null) {
            require(!hasView, "CAMERA needs a place to look from");
            return;
        }
        require(step.to().y() != null, "CAMERA needs the height of its place");
        require(StringUtils.isNotBlank(step.lookAt()) != (step.yaw() != null), "CAMERA needs either lookAt or yaw");
        require(
                step.pitch() == null || step.yaw() != null && Math.abs(step.pitch()) < 90,
                "The pitch belongs to the yaw and is less than 90");
        if (StringUtils.isNotBlank(step.lookAt())) {
            requireEntity(world, step.lookAt());
        }
    }

    private void requireEntity(WorldId world, String name) {
        require(StringUtils.isNotBlank(name), "The name of an entity is missing");
        require(
                entityService.findByWorldId(world).stream().anyMatch(entity -> name.equals(entity.getName())),
                "There is no entity " + name + " in " + world.getId());
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    private static WorldId baseWorld(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId();
    }
}
