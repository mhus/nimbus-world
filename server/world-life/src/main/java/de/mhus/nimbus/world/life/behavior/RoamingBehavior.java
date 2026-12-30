package de.mhus.nimbus.world.life.behavior;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.config.WorldLifeSettings;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.movement.RoamingMovement;
import de.mhus.nimbus.world.life.util.EntityServerData;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Slow-moving passive animals that roam around.
 *
 * Behavior pattern:
 * - Generates pathways every 5 seconds (configurable)
 * - Random walk in random directions
 * - Turns to the new direction, moves along 5 waypoints without a stop
 * - Idle pause at the end of the pathway (1-3 seconds)
 * - The movement decides where they can go
 */
@RequiredArgsConstructor
@Slf4j
abstract class RoamingBehavior implements EntityBehavior {

    // Configuration constants
    private static final int DEFAULT_WAYPOINTS_PER_PATH = 5;
    private static final double DEFAULT_ROAM_RADIUS = 20.0;
    private static final long DEFAULT_MIN_IDLE_DURATION_MS = 1000;
    private static final long DEFAULT_MAX_IDLE_DURATION_MS = 3000;
    /** Time to turn to the new direction. */
    private static final long TURN_DURATION_MS = 400;
    /** Time to change from walking to standing. */
    private static final long STOP_DURATION_MS = 200;

    private final RoamingMovement movement;
    private final WorldLifeSettings properties;
    private final Random random = new Random();

    @Override
    public EntityPathway update(WEntity entity, SimulationState state, long currentTime, WorldId worldId, int epoch) {
        // Check if we need a new pathway (with interval check)
        if (!needsNewPathwayWithInterval(state, currentTime)) {
            return null;
        }

        // Generate new pathway
        return generatePathway(entity, state, currentTime, worldId, epoch);
    }

    /**
     * Check if entity needs new pathway, considering both expiration and interval.
     */
    private boolean needsNewPathwayWithInterval(SimulationState state, long currentTime) {
        if (!needsNewPathway(state, currentTime)) {
            return false;
        }

        // Check minimum interval between pathways
        long timeSinceLastPathway = currentTime - state.getLastPathwayTime();
        return timeSinceLastPathway >= properties.getPathwayIntervalMs();
    }

    /**
     * Generate a new pathway for the entity.
     * If the entity is outside its roam radius (relative to middlePoint/spawn),
     * it generates a path back towards the center instead of a random direction.
     */
    private EntityPathway generatePathway(
            WEntity entity, SimulationState state, long currentTime, WorldId worldId, int epoch) {
        // Get entity's current position (server-side simulation data)
        Vector3 currentPosition = entity.getPosition();
        if (currentPosition == null) {
            log.warn("Entity has no position: {}", entity.getName());
            return null;
        }

        // Ensure start position is at a valid height
        int startY = movement.findStartPosition(worldId, currentPosition.getX(), currentPosition.getZ(), epoch);

        if (startY < 0) {
            log.trace("Entity {} is at a place where it can not move", entity.getName());
            return null;
        }

        Vector3 startPosition = new Vector3();
        startPosition.setX(currentPosition.getX());
        startPosition.setY((double) startY);
        startPosition.setZ(currentPosition.getZ());

        // Determine direction: if too far from home, head back; otherwise random
        Vector3 direction = chooseDirection(entity, startPosition);

        // Get entity speed (default to 1.0 blocks/second)
        double speed = entity.getSpeed() != null ? entity.getSpeed() : 1.0;

        // Generate waypoints, the entity turns before it starts to move
        List<Waypoint> movementWaypoints = movement.generatePathway(
                worldId,
                startPosition,
                direction,
                DEFAULT_WAYPOINTS_PER_PATH,
                speed,
                currentTime + TURN_DURATION_MS,
                epoch);

        if (movementWaypoints.isEmpty()) {
            log.trace("No valid waypoints generated for entity {}", entity.getName());
            return null;
        }

        List<Waypoint> waypoints = new ArrayList<>();
        waypoints.add(createTurn(entity, movementWaypoints.getFirst(), currentTime));
        waypoints.addAll(movementWaypoints);
        addIdlePause(waypoints);

        // Create pathway
        EntityPathway pathway = EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .waypoints(waypoints)
                .isLooping(false)
                .idlePose(ENTITY_POSES.IDLE)
                .build();

        log.trace("Generated pathway for entity {}: {} waypoints", entity.getName(), waypoints.size());

        return pathway;
    }

    /**
     * Choose movement direction based on distance to home position.
     * If entity is outside its roam_radius, returns direction towards middlePoint.
     * Otherwise returns a random direction.
     */
    private Vector3 chooseDirection(WEntity entity, Vector3 currentPos) {
        Vector3 homePos = entity.getMiddlePoint() != null ? entity.getMiddlePoint() : entity.getPosition();
        if (homePos == null) return movement.getRandomDirection();

        double roamRadius = EntityServerData.getDouble(entity, "roam_radius", DEFAULT_ROAM_RADIUS);
        if (roamRadius <= 0) return movement.getRandomDirection();

        double dx = currentPos.getX() - homePos.getX();
        double dz = currentPos.getZ() - homePos.getZ();
        double distFromHome = Math.sqrt(dx * dx + dz * dz);

        if (distFromHome > roamRadius) {
            // Head back towards home
            double length = distFromHome;
            log.trace(
                    "Entity {} is {} blocks from home (radius={}), heading back",
                    entity.getName(),
                    String.format("%.1f", distFromHome),
                    roamRadius);
            return Vector3.builder().x(-dx / length).y(0.0).z(-dz / length).build();
        }

        return movement.getRandomDirection();
    }

    /** The entity still looks into its last direction. */
    private Waypoint createTurn(WEntity entity, Waypoint start, long currentTime) {
        return Waypoint.builder()
                .timestamp(currentTime)
                .target(start.getTarget())
                .rotation(entity.getRotation() != null ? entity.getRotation() : start.getRotation())
                .pose(start.getPose())
                .build();
    }

    /** The entity stops at the last waypoint and rests there for a moment. */
    private void addIdlePause(List<Waypoint> waypoints) {
        Waypoint last = waypoints.getLast();
        long idleDuration = random.nextLong(DEFAULT_MIN_IDLE_DURATION_MS, DEFAULT_MAX_IDLE_DURATION_MS);
        for (long duration : new long[] {STOP_DURATION_MS, idleDuration}) {
            waypoints.add(Waypoint.builder()
                    .timestamp(last.getTimestamp() + duration)
                    .target(last.getTarget())
                    .rotation(last.getRotation())
                    .pose(ENTITY_POSES.IDLE)
                    .build());
        }
    }
}
