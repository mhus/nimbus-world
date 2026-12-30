package de.mhus.nimbus.world.life.behavior;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.util.EntityServerData;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Stands at its middle point, for traders, guards and others that have to be found at their place. The server
 * parameter stand_yaw is the direction it looks to in degrees: 0 north, 90 east, 180 south, 270 west.
 */
@Component
public class StandingBehavior implements EntityBehavior {

    private static final long DURATION_MS = 20_000;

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
        Rotation rotation = Rotation.builder()
                .y(EntityServerData.getDouble(entity, "stand_yaw", 0))
                .build();
        return EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .waypoints(
                        List.of(stand(place, rotation, currentTime), stand(place, rotation, currentTime + DURATION_MS)))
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
