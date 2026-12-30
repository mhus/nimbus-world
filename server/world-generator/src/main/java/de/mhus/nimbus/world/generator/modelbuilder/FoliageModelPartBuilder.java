package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Builds a rounded crown of one or more balls of leaves that grow together. Only its surface is made of blocks. The
 * cursor is not moved.
 *
 * Parameters, 'radius' can also be a range of radiusFrom and radiusTo:
 * - blockType (String) or blockTypes (List): block types with the shape CUBE
 * - at (List, default [tips, top]): places of the balls: 'tips' of the branches, 'top' of the trunk, 'ground' around
 *   the cursor
 * - count (int, default 1), spread (default 0): number of balls on the ground and their distance to the cursor
 * - radius (default 2)
 * - flatness (default 0.8): height of a ball compared to its width
 * - lift (default 0): moves the balls up
 * - roughness (default 0.15): how uneven the surface is
 * - density (default 1): part of the blocks that is not left out
 */
@Component
public class FoliageModelPartBuilder implements ModelPartBuilder {

    /** The 8 corners of a block in the order of the client. */
    private static final int[][] CORNERS = {
        {0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}, {0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {0, 1, 1}
    };

    /** Neighbor at each side in the order of the bits of the face visibility. */
    private static final int[][] SIDES = {{0, 1, 0}, {0, -1, 0}, {-1, 0, 0}, {1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

    private static final int FIXED_VISIBILITY = 64;

    /** Corners are moved to the surface by this at most, more would turn blocks inside out. */
    private static final double MAX_SHIFT = 0.6;

    @Override
    public String name() {
        return "foliage";
    }

    /** Ball of leaves that may be flat. */
    private record Ball(Vec3 center, double radius, double height) {

        /** Distance to the center, 1 at the surface. */
        double distance(Vec3 point) {
            Vec3 offset = point.minus(center);
            return new Vec3(offset.x() / radius, offset.y() / height, offset.z() / radius).length();
        }

        Vec3 surfaceNextTo(Vec3 point) {
            double distance = distance(point);
            return distance == 0 ? point : center.plus(point.minus(center).times(1 / distance));
        }
    }

    @Override
    public void buildPart(ModelBuilderContext context, ResolvedStep step) throws ModelBuilderException {
        List<EditBlockPainter> painters = context.createPainters(step);
        List<Ball> balls = createBalls(context, step);
        double density = step.getDouble("density", 1);
        double roughness = step.getDouble("roughness", 0.15);
        long seed = context.getRandom().nextLong();

        Set<Vector3Int> crown = new HashSet<>();
        for (Ball ball : balls) {
            fill(context, ball, crown);
        }
        crown.removeIf(position -> context.getRandom().nextDouble() >= density);

        List<Vector3Int> ordered = crown.stream()
                .sorted(Comparator.comparingInt(Vector3Int::getY)
                        .thenComparingInt(Vector3Int::getX)
                        .thenComparingInt(Vector3Int::getZ))
                .toList();
        Set<Vector3Int> limbs = new HashSet<>(context.getOccupied());
        for (Vector3Int position : ordered) {
            if (!context.isFree(position) || isInside(position, crown)) {
                continue;
            }
            Vec3 middle = centerOf(position);
            context.paintShaped(
                    context.pick(painters),
                    position,
                    toOffsets(position, crown, balls, nearest(balls, middle), roughness, seed),
                    FIXED_VISIBILITY | visibleSides(position, crown, limbs));
            if (!crown.contains(neighbor(position, 0, -1, 0))) {
                context.getEaves().add(middle);
            }
        }
    }

    private static List<Ball> createBalls(ModelBuilderContext context, ResolvedStep step) throws ModelBuilderException {
        List<String> places = step.getStringList("at");
        if (places.isEmpty()) {
            places = List.of("tips", "top");
        }
        List<Vec3> centers = new ArrayList<>();
        for (String place : places) {
            switch (place) {
                case "tips" -> centers.addAll(context.getTips());
                case "top" -> centers.add(context.top());
                case "ground" -> {
                    int count = context.randomInt(step, "count", 1);
                    double heading = context.getRandom().nextDouble() * 2 * Math.PI;
                    for (int index = 0; index < count; index++) {
                        double distance = index == 0 ? 0 : step.getDouble("spread", 0);
                        centers.add(context.cursorBase()
                                .plus(Vec3.direction(heading + index * BranchesModelPartBuilder.GOLDEN_ANGLE, 0)
                                        .times(distance)));
                    }
                }
                default -> throw new ModelBuilderException("foliage: unknown place '" + place + "'");
            }
        }
        double flatness = step.getDouble("flatness", 0.8);
        Vec3 lift = Vec3.UP.times(step.getDouble("lift", 0));
        List<Ball> balls = new ArrayList<>();
        for (Vec3 center : centers) {
            double radius = context.randomDouble(step, "radius", 2);
            balls.add(new Ball(center.plus(lift), radius, radius * flatness));
        }
        return balls;
    }

    private static void fill(ModelBuilderContext context, Ball ball, Set<Vector3Int> crown) {
        Vector3Int low = ball.center()
                .minus(new Vec3(ball.radius(), ball.height(), ball.radius()))
                .toPosition();
        Vector3Int high = ball.center()
                .plus(new Vec3(ball.radius(), ball.height(), ball.radius()))
                .toPosition();
        for (int y = Math.max(low.getY(), context.getStartY()); y <= high.getY(); y++) {
            for (int x = low.getX(); x <= high.getX(); x++) {
                for (int z = low.getZ(); z <= high.getZ(); z++) {
                    Vector3Int position = Vector3Int.builder().x(x).y(y).z(z).build();
                    if (ball.distance(centerOf(position)) <= 1) {
                        crown.add(position);
                    }
                }
            }
        }
    }

    /** All positions around are part of the crown as well, nothing would be seen of it. */
    private static boolean isInside(Vector3Int position, Set<Vector3Int> crown) {
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (!crown.contains(neighbor(position, x, y, z))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static int visibleSides(Vector3Int position, Set<Vector3Int> crown, Set<Vector3Int> limbs) {
        int visible = 0;
        for (int side = 0; side < SIDES.length; side++) {
            Vector3Int next = neighbor(position, SIDES[side][0], SIDES[side][1], SIDES[side][2]);
            if (!crown.contains(next) || limbs.contains(next)) {
                visible |= 1 << side;
            }
        }
        return visible;
    }

    /** Offsets of the corners and the center of the ball, the client lights the block like a part of the ball. */
    private static double[] toOffsets(
            Vector3Int position, Set<Vector3Int> crown, List<Ball> balls, Ball ball, double roughness, long seed) {
        double[] offsets = new double[(CORNERS.length + 1) * 3];
        for (int corner = 0; corner < CORNERS.length; corner++) {
            Vector3Int place = neighbor(position, CORNERS[corner][0], CORNERS[corner][1], CORNERS[corner][2]);
            set(offsets, corner, shiftOf(place, crown, balls, roughness, seed));
        }
        set(offsets, CORNERS.length, ball.center().relativeTo(position));
        return offsets;
    }

    /** Depends on the place only, so blocks that share the corner stay closed. */
    private static Vec3 shiftOf(
            Vector3Int corner, Set<Vector3Int> crown, List<Ball> balls, double roughness, long seed) {
        boolean surrounded = true;
        for (int[] offset : CORNERS) {
            surrounded &= crown.contains(neighbor(corner, -offset[0], -offset[1], -offset[2]));
        }
        if (surrounded) {
            return new Vec3(0, 0, 0);
        }
        Vec3 point = new Vec3(corner.getX(), corner.getY(), corner.getZ());
        Vec3 shift = nearest(balls, point).surfaceNextTo(point).minus(point);
        if (shift.length() > 1) {
            // Next to a gap inside of the crown
            return new Vec3(0, 0, 0);
        }
        if (shift.length() > MAX_SHIFT) {
            shift = shift.times(MAX_SHIFT / shift.length());
        }
        return shift.plus(
                new Vec3(noise(corner, seed), noise(corner, seed + 1), noise(corner, seed + 2)).times(roughness));
    }

    /** Random value from -1 to 1 that is always the same for a place. */
    private static double noise(Vector3Int place, long seed) {
        long hash = seed * 0x9E3779B97F4A7C15L
                + place.getX() * 0xC2B2AE3D27D4EB4FL
                + place.getY() * 0x165667B19E3779F9L
                + place.getZ() * 0xD6E8FEB86659FD93L;
        hash = (hash ^ (hash >>> 32)) * 0xD6E8FEB86659FD93L;
        hash = (hash ^ (hash >>> 29)) * 0x9E3779B97F4A7C15L;
        return (hash >> 32) / (double) Integer.MAX_VALUE;
    }

    private static Ball nearest(List<Ball> balls, Vec3 point) {
        return balls.stream()
                .min(Comparator.comparingDouble(ball -> ball.distance(point)))
                .orElseThrow();
    }

    private static Vec3 centerOf(Vector3Int position) {
        return new Vec3(position.getX() + 0.5, position.getY() + 0.5, position.getZ() + 0.5);
    }

    private static Vector3Int neighbor(Vector3Int position, int x, int y, int z) {
        return Vector3Int.builder()
                .x(position.getX() + x)
                .y(position.getY() + y)
                .z(position.getZ() + z)
                .build();
    }

    private static void set(double[] offsets, int index, Vec3 value) {
        offsets[index * 3] = value.x();
        offsets[index * 3 + 1] = value.y();
        offsets[index * 3 + 2] = value.z();
    }
}
