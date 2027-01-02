package de.mhus.nimbus.world.life.movement;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.TerrainService;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Goes straight to a place. It follows the ground, but does not go around obstacles. */
@Component
@RequiredArgsConstructor
public class DirectWalk {

    private static final long TURN_MS = 300;
    /** Higher steps are the wall or the roof of something, it goes on at the height it has. */
    private static final int MAX_STEP = 2;

    private static final int SEARCH_ABOVE = 3;

    private final TerrainService terrainService;

    /**
     * @param from where and when it begins
     * @param toY  null for the height of the ground
     * @return waypoints that follow to the first one, it stands at the last
     */
    public List<Waypoint> walk(
            WorldId worldId,
            int epoch,
            Waypoint from,
            double toX,
            Double toY,
            double toZ,
            double speed,
            ENTITY_POSES pose) {
        Vector3 start = from.getTarget();
        Vector3 target = Vector3.builder().x(toX).y(start.getY()).z(toZ).build();
        double length = Math.hypot(toX - start.getX(), toZ - start.getZ());
        Rotation rotation =
                Rotation.builder().y(yaw(start, target, from.getRotation())).build();
        List<Waypoint> waypoints = new ArrayList<>();
        long time = from.getTimestamp();
        waypoints.add(waypoint(time, start, from.getRotation(), pose));
        time += TURN_MS;
        waypoints.add(waypoint(time, start, rotation, pose));

        int steps = (int) Math.ceil(length);
        double height = start.getY();
        for (int step = 1; step <= steps; step++) {
            double part = (double) step / steps;
            double x = start.getX() + (toX - start.getX()) * part;
            double z = start.getZ() + (toZ - start.getZ()) * part;
            height = step == steps && toY != null ? toY : groundAt(worldId, epoch, x, z, height);
            time += Math.round(length / steps / speed * 1000);
            waypoints.add(waypoint(time, Vector3.builder().x(x).y(height).z(z).build(), rotation, pose));
        }
        waypoints.add(waypoint(time, waypoints.getLast().getTarget(), rotation, ENTITY_POSES.IDLE));
        return waypoints;
    }

    private double groundAt(WorldId worldId, int epoch, double x, double z, double height) {
        int ground = terrainService.getGroundHeight(
                worldId, (int) Math.floor(x), (int) Math.floor(z), (int) height + SEARCH_ABOVE, false, epoch);
        return ground < 0 || Math.abs(ground - height) > MAX_STEP ? height : ground;
    }

    /** @return direction in degrees, that of the given rotation if both are at the same place */
    public static double yaw(Vector3 from, Vector3 to, Rotation otherwise) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        if (Math.hypot(dx, dz) < 0.01) {
            return otherwise == null ? 0 : otherwise.getY();
        }
        return Math.toDegrees(Math.atan2(dx, dz));
    }

    private static Waypoint waypoint(long time, Vector3 target, Rotation rotation, ENTITY_POSES pose) {
        return Waypoint.builder()
                .timestamp(time)
                .target(target)
                .rotation(rotation)
                .pose(pose)
                .build();
    }
}
