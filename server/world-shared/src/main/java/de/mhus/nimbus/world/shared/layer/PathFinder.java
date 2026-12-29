package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import lombok.RequiredArgsConstructor;

/**
 * Finds a walkable route over the ground. Positions are those of the surface blocks
 * of the path, which climbs at most one block with each step.
 */
@RequiredArgsConstructor
class PathFinder {

    static final int MAX_CUT = 3;
    static final int MAX_FILL = 6;

    private static final int MAX_STATES = 400_000;
    /** How far a route may lead around the straight connection. */
    private static final int MARGIN = 32;

    private static final double CLIMB_COST = 0.8;
    private static final double TURN_COST = 0.6;
    private static final double EARTHWORK_COST = 0.15;
    private static final double OBSTACLE_COST = 1;

    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final Terrain terrain;
    private final int width;
    private final boolean edged;

    /** What a path has to respect. */
    interface Terrain {

        /** Height of the highest ground block, null if a path cannot lead over the column. */
        Integer ground(int x, int z);

        /** Whether a path with its surface at y hits nothing but ground, including the headroom. */
        boolean isFree(int x, int y, int z);
    }

    /** A column of the path. */
    record Column(int x, int z) {}

    /**
     * @param y    height of the surface block
     * @param edge part of the border
     */
    record Surface(int y, boolean edge) {}

    private record Step(Vector3Int position, Vector3Int from, double cost, double estimate) {}

    /** Center line of the path from start to end, both included. */
    List<Vector3Int> findRoute(Vector3Int start, Vector3Int end) {
        PriorityQueue<Step> open = new PriorityQueue<>((a, b) -> Double.compare(a.estimate(), b.estimate()));
        Map<Vector3Int, Vector3Int> visited = new HashMap<>();
        open.add(new Step(start, null, 0, 0));
        while (!open.isEmpty()) {
            Step step = open.poll();
            if (visited.containsKey(step.position())) {
                continue;
            }
            visited.put(step.position(), step.from());
            if (step.position().equals(end)) {
                return trace(visited, end);
            }
            if (visited.size() > MAX_STATES) {
                throw new IllegalArgumentException(
                        "The search for a route takes too long, add points between start and end");
            }
            addNeighbours(open, visited, step, start, end);
        }
        throw new IllegalArgumentException("There is no route from " + text(start) + " to " + text(end)
                + " that climbs one block per step. Move the points or add some between them");
    }

    private void addNeighbours(
            PriorityQueue<Step> open,
            Map<Vector3Int, Vector3Int> visited,
            Step step,
            Vector3Int start,
            Vector3Int end) {
        Vector3Int position = step.position();
        for (int[] direction : DIRECTIONS) {
            int x = position.getX() + direction[0];
            int z = position.getZ() + direction[1];
            if (isOutside(x, start.getX(), end.getX()) || isOutside(z, start.getZ(), end.getZ())) {
                continue;
            }
            for (int climb = -1; climb <= 1; climb++) {
                Vector3Int next = vector(x, position.getY() + climb, z);
                if (visited.containsKey(next) || !isPassable(next)) {
                    continue;
                }
                boolean turn = step.from() != null
                        && (position.getX() - step.from().getX() != direction[0]
                                || position.getZ() - step.from().getZ() != direction[1]);
                double cost = step.cost()
                        + 1
                        + Math.abs(climb) * CLIMB_COST
                        + (turn ? TURN_COST : 0)
                        + crossSectionCost(next);
                double distance = Math.abs(end.getX() - x) + Math.abs(end.getZ() - z);
                open.add(new Step(next, position, cost, cost + distance));
            }
        }
    }

    boolean isPassable(Vector3Int position) {
        Integer ground = terrain.ground(position.getX(), position.getZ());
        return ground != null
                && position.getY() >= ground - MAX_CUT
                && position.getY() <= ground + MAX_FILL
                && terrain.isFree(position.getX(), position.getY(), position.getZ());
    }

    private double crossSectionCost(Vector3Int center) {
        double cost = 0;
        for (Column column : crossSection(center)) {
            Integer ground = terrain.ground(column.x(), column.z());
            if (ground == null || !terrain.isFree(column.x(), center.getY(), column.z())) {
                cost += OBSTACLE_COST;
            } else {
                cost += Math.abs(center.getY() - ground) * EARTHWORK_COST;
            }
        }
        return cost;
    }

    /**
     * All columns of the path with its full width. Columns with an obstacle are
     * included, a height comes from the closest step of the route.
     */
    Map<Column, Surface> widen(List<Vector3Int> route) {
        Map<Column, Surface> surfaces = new LinkedHashMap<>();
        Map<Column, Integer> distances = new HashMap<>();
        Set<Column> lane = new HashSet<>();
        for (int index = 0; index < route.size(); index++) {
            Vector3Int center = route.get(index);
            for (Column column : crossSection(center)) {
                if (isBeyondEnd(route, index, column)) {
                    continue;
                }
                int dx = column.x() - center.getX();
                int dz = column.z() - center.getZ();
                if (isLane(dx) && isLane(dz)) {
                    lane.add(column);
                }
                int distance = Math.abs(dx) + Math.abs(dz);
                if (distance < distances.getOrDefault(column, Integer.MAX_VALUE)) {
                    distances.put(column, distance);
                    surfaces.put(column, new Surface(center.getY(), false));
                }
            }
        }
        surfaces.replaceAll((column, surface) -> new Surface(surface.y(), !lane.contains(column)));
        return surfaces;
    }

    private List<Column> crossSection(Vector3Int center) {
        int border = edged ? 1 : 0;
        List<Column> columns = new ArrayList<>();
        for (int dx = laneFrom() - border; dx <= laneTo() + border; dx++) {
            for (int dz = laneFrom() - border; dz <= laneTo() + border; dz++) {
                columns.add(new Column(center.getX() + dx, center.getZ() + dz));
            }
        }
        return columns;
    }

    private boolean isLane(int offset) {
        return offset >= laneFrom() && offset <= laneTo();
    }

    private int laneFrom() {
        return -((width - 1) / 2);
    }

    private int laneTo() {
        return width / 2;
    }

    /** The path ends with its first and last step, so that the border does not close it. */
    private static boolean isBeyondEnd(List<Vector3Int> route, int index, Column column) {
        if (route.size() < 2) {
            return false;
        }
        boolean first = index == 0;
        if (!first && index != route.size() - 1) {
            return false;
        }
        Vector3Int end = route.get(index);
        Vector3Int inner = route.get(first ? 1 : index - 1);
        int outwards = (column.x() - end.getX()) * (end.getX() - inner.getX())
                + (column.z() - end.getZ()) * (end.getZ() - inner.getZ());
        return outwards > 0;
    }

    private static boolean isOutside(int value, int start, int end) {
        return value < Math.min(start, end) - MARGIN || value > Math.max(start, end) + MARGIN;
    }

    private static List<Vector3Int> trace(Map<Vector3Int, Vector3Int> visited, Vector3Int end) {
        List<Vector3Int> route = new ArrayList<>();
        for (Vector3Int position = end; position != null; position = visited.get(position)) {
            route.add(position);
        }
        Collections.reverse(route);
        return route;
    }

    private static String text(Vector3Int position) {
        return position.getX() + "," + position.getY() + "," + position.getZ();
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
