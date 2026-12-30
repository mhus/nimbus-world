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

    /**
     * The first waypoint is the start position at the current time, so the entity is moved from there.
     *
     * @return waypoints in the direction, less if there is an obstacle, none if the entity can not move
     */
    List<Waypoint> generatePathway(
            WorldId worldId,
            Vector3 startPosition,
            Vector3 direction,
            int waypointCount,
            double speed,
            long currentTime,
            int epoch);

    /** Adds the start position in front of the waypoints, looking to the first one. */
    static void addStart(List<Waypoint> waypoints, Vector3 startPosition, long startTime) {
        if (waypoints.isEmpty()) return;
        Waypoint first = waypoints.getFirst();
        waypoints.addFirst(Waypoint.builder()
                .timestamp(startTime)
                .target(startPosition)
                .rotation(first.getRotation())
                .pose(first.getPose())
                .build());
    }
}
