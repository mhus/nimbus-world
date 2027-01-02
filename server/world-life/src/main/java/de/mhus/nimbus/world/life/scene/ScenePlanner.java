package de.mhus.nimbus.world.life.scene;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.movement.DirectWalk;
import de.mhus.nimbus.world.shared.world.SceneService.Action;
import de.mhus.nimbus.world.shared.world.SceneService.Place;
import de.mhus.nimbus.world.shared.world.SceneService.Scene;
import de.mhus.nimbus.world.shared.world.SceneService.Step;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Makes a pathway for every actor out of the steps of a scene. All of it is known when the scene begins, so there is
 * nothing to coordinate while it is played.
 */
@Component
@RequiredArgsConstructor
public class ScenePlanner {

    private static final double WALK_SPEED = 2;
    private static final double RUN_SPEED = 5;
    private static final double POSE_SECONDS = 2;
    private static final double TURN_SECONDS = 0.5;
    private static final double MIN_SPEAK_SECONDS = 3;
    private static final double SPEAK_SECONDS_PER_LETTER = 0.07;

    private final DirectWalk directWalk;

    /**
     * @param parts   of those who do something
     * @param shots   of the camera, empty if the scene does not use it
     * @param seconds how long the scene takes
     */
    public record Plan(List<ScenePart> parts, List<SceneCamera.Shot> shots, double seconds) {}

    /**
     * @param present where the entities are at the moment, steps of others are left out but take their time
     */
    public Plan plan(Scene scene, Map<String, Waypoint> present, WorldId worldId, int epoch, long currentTime) {
        Map<String, Track> tracks = new LinkedHashMap<>();
        long begin = currentTime;
        long end = currentTime;
        long cameraEnd = currentTime;
        List<SceneCamera.Shot> shots = new ArrayList<>();
        for (Step step : scene.steps()) {
            begin = step.isTogether() ? begin : end;
            if (step.action() == Action.CAMERA) {
                shots.add(shot(step, begin - currentTime));
                cameraEnd = begin + millis(step, 0);
                continue;
            }
            Track track = track(tracks, present, step.actor(), currentTime);
            end = Math.max(end, play(step, track, tracks, present, begin, worldId, epoch));
        }
        long endsAt = Math.max(end, cameraEnd);
        return new Plan(
                tracks.values().stream().map(track -> track.toPart(endsAt)).toList(),
                shots,
                (endsAt - currentTime) / 1000.0);
    }

    private static SceneCamera.Shot shot(Step step, long at) {
        Place place = step.to();
        return place == null
                ? new SceneCamera.Shot(at, step.seconds(), null, null, null, null, null, null)
                : new SceneCamera.Shot(
                        at, step.seconds(), place.x(), place.y(), place.z(), step.lookAt(), step.yaw(), step.pitch());
    }

    /** @return when the step is done */
    private long play(
            Step step,
            Track track,
            Map<String, Track> tracks,
            Map<String, Waypoint> present,
            long begin,
            WorldId worldId,
            int epoch) {
        switch (step.action()) {
            case WALK -> {
                if (track == null) return begin;
                ENTITY_POSES pose = step.pose() == null ? ENTITY_POSES.WALK : step.pose();
                double speed = step.speed() != null ? step.speed() : usualSpeed(pose);
                track.standUntil(begin);
                track.follow(directWalk.walk(
                        worldId,
                        epoch,
                        track.last(),
                        step.to().x(),
                        step.to().y(),
                        step.to().z(),
                        speed,
                        pose));
                return track.time();
            }
            case TURN -> {
                if (track == null) return begin;
                track.standUntil(begin);
                track.turn(yawOf(step, track, tracks, present), millis(step, TURN_SECONDS));
                return track.time();
            }
            case POSE -> {
                long end = begin + millis(step, POSE_SECONDS);
                if (track != null) {
                    track.standUntil(begin);
                    track.pose(step.pose(), end);
                }
                return end;
            }
            case SAY -> {
                long duration = millis(step, speakSeconds(step.text()));
                if (track != null) {
                    track.lines.add(new ScenePart.Line(begin, step.text(), duration / 1000.0));
                }
                return begin + duration;
            }
            default -> {
                return begin + millis(step, 0);
            }
        }
    }

    private static Track track(
            Map<String, Track> tracks, Map<String, Waypoint> present, String actor, long currentTime) {
        Waypoint place = actor == null ? null : present.get(actor);
        return place == null ? null : tracks.computeIfAbsent(actor, name -> new Track(name, place, currentTime));
    }

    private static double yawOf(Step step, Track track, Map<String, Track> tracks, Map<String, Waypoint> present) {
        if (step.yaw() != null) return step.yaw();
        Track other = tracks.get(step.lookAt());
        Waypoint target = other != null ? other.last() : present.get(step.lookAt());
        Waypoint own = track.last();
        return target == null
                ? own.getRotation().getY()
                : DirectWalk.yaw(own.getTarget(), target.getTarget(), own.getRotation());
    }

    private static double usualSpeed(ENTITY_POSES pose) {
        return pose == ENTITY_POSES.RUN || pose == ENTITY_POSES.SPRINT ? RUN_SPEED : WALK_SPEED;
    }

    /** Several languages are in the text, so it is rather too long. */
    private static double speakSeconds(String text) {
        int languages = text.startsWith("¶") ? text.split("&").length : 1;
        return Math.max(MIN_SPEAK_SECONDS, text.length() * SPEAK_SECONDS_PER_LETTER / languages);
    }

    private static long millis(Step step, double defaultSeconds) {
        return Math.round((step.seconds() != null ? step.seconds() : defaultSeconds) * 1000);
    }

    /** The way of one actor as far as it is planned. */
    private static final class Track {
        private final String actor;
        private final long startAt;
        private final List<Waypoint> waypoints = new ArrayList<>();
        private final List<ScenePart.Line> lines = new ArrayList<>();

        private Track(String actor, Waypoint place, long startAt) {
            this.actor = actor;
            this.startAt = startAt;
            add(startAt, place.getTarget(), rotationOf(place), ENTITY_POSES.IDLE);
        }

        private static Rotation rotationOf(Waypoint place) {
            return place.getRotation() != null
                    ? place.getRotation()
                    : Rotation.builder().y(0).build();
        }

        private Waypoint last() {
            return waypoints.getLast();
        }

        private long time() {
            return last().getTimestamp();
        }

        /** A step that begins together with another one of the same actor waits for it. */
        private void standUntil(long time) {
            pose(ENTITY_POSES.IDLE, time);
        }

        /** Two waypoints at the same time change the pose at once. */
        private void pose(ENTITY_POSES pose, long until) {
            if (until <= time()) return;
            Waypoint last = last();
            add(last.getTimestamp(), last.getTarget(), last.getRotation(), pose);
            add(until, last.getTarget(), last.getRotation(), pose);
        }

        private void turn(double yaw, long duration) {
            Waypoint last = last();
            add(last.getTimestamp(), last.getTarget(), last.getRotation(), ENTITY_POSES.IDLE);
            add(
                    last.getTimestamp() + duration,
                    last.getTarget(),
                    Rotation.builder().y(yaw).build(),
                    ENTITY_POSES.IDLE);
        }

        private void follow(List<Waypoint> way) {
            waypoints.addAll(way);
        }

        private void add(long time, Vector3 target, Rotation rotation, ENTITY_POSES pose) {
            waypoints.add(Waypoint.builder()
                    .timestamp(time)
                    .target(target)
                    .rotation(rotation)
                    .pose(pose)
                    .build());
        }

        private ScenePart toPart(long endsAt) {
            Waypoint last = last();
            add(last.getTimestamp(), last.getTarget(), last.getRotation(), ENTITY_POSES.IDLE);
            standUntil(endsAt);
            EntityPathway pathway = EntityPathway.builder()
                    .entityId(actor)
                    .startAt(startAt)
                    .waypoints(waypoints)
                    .isLooping(false)
                    .idlePose(ENTITY_POSES.IDLE)
                    .build();
            return new ScenePart(pathway, lines, endsAt);
        }
    }
}
