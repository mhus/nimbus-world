package de.mhus.nimbus.world.life.behavior;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.movement.DirectWalk;
import de.mhus.nimbus.world.life.util.EntityServerData;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Stands at its middle point, for traders, guards and others that have to be found at their place. If something took it
 * away from there, like a scene or a fight, it walks back. The server
 * parameter stand_yaw is the direction it looks to in degrees: 0 north, 90 east, 180 south, 270 west.
 */
@Component
@RequiredArgsConstructor
public class StandingBehavior implements EntityBehavior {

    private static final long DURATION_MS = 20_000;
    private static final double WALK_SPEED = 2;
    private static final double AT_PLACE = 0.5;

    private final DirectWalk directWalk;

    @Override
    public String getBehaviorType() {
        return "StandingBehavior";
    }

    @Override
    public EntityPathway update(WEntity entity, SimulationState state, long currentTime, WorldId worldId, int epoch) {
        Vector3 place = entity.getMiddlePoint() != null ? entity.getMiddlePoint() : entity.getPosition();
        if (place == null || !needsNewPathway(state, currentTime)) {
            return null;
        }
        if (state.getCurrentPathway() != null && isAway(entity.getPosition(), place)) {
            return pathway(entity, currentTime, walkBack(entity, place, currentTime, worldId, epoch));
        }
        Rotation rotation = Rotation.builder()
                .y(EntityServerData.getDouble(entity, "stand_yaw", 0))
                .build();
        return pathway(
                entity,
                currentTime,
                List.of(stand(place, rotation, currentTime), stand(place, rotation, currentTime + DURATION_MS)));
    }

    private static boolean isAway(Vector3 position, Vector3 place) {
        return position != null
                && Math.hypot(position.getX() - place.getX(), position.getZ() - place.getZ()) > AT_PLACE;
    }

    private List<Waypoint> walkBack(WEntity entity, Vector3 place, long currentTime, WorldId worldId, int epoch) {
        Rotation rotation = entity.getRotation() != null
                ? entity.getRotation()
                : Rotation.builder().y(0).build();
        return directWalk.walk(
                worldId,
                epoch,
                stand(entity.getPosition(), rotation, currentTime),
                place.getX(),
                place.getY(),
                place.getZ(),
                WALK_SPEED,
                ENTITY_POSES.WALK);
    }

    private static EntityPathway pathway(WEntity entity, long currentTime, List<Waypoint> waypoints) {
        return EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .waypoints(waypoints)
                .isLooping(false)
                .idlePose(ENTITY_POSES.IDLE)
                .build();
    }

    private static Waypoint stand(Vector3 place, Rotation rotation, long timestamp) {
        return Waypoint.builder()
                .timestamp(timestamp)
                .target(place)
                .rotation(rotation)
                .pose(ENTITY_POSES.IDLE)
                .build();
    }
}
