package de.mhus.nimbus.world.life.movement;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;

/** Finds the places where an entity can go to. */
public interface RoamingMovement {

    /** @return height at this column, negative if the entity can not be there */
    int findStartPosition(WorldId worldId, double x, double z, int epoch);

    /** @return horizontal direction */
    Vector3 getRandomDirection();

    /** @return waypoints in the direction, less or none if there is an obstacle */
    List<Waypoint> generatePathway(
            WorldId worldId,
            Vector3 startPosition,
            Vector3 direction,
            int waypointCount,
            double speed,
            long currentTime,
            int epoch);
}
