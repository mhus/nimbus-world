package de.mhus.nimbus.world.generator.map;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds paths of ordinary blocks like stone and dirt. Unlike natural ground they are narrow, long and have no steps
 * higher than a block. What covers much of the hex is natural ground, even if it is in stripes.
 */
class PathDetector {

    /** Half of the square around a column in which a path must be the smaller part. */
    private static final int NEARBY = 8;

    private static final double MAX_SHARE = 0.45;
    private static final double MAX_SHARE_OF_HEX = 0.08;
    private static final int MIN_COLUMNS = 25;
    private static final int MIN_LENGTH = 16;
    private static final double MAX_WIDTH = 6;

    private final HexMapData data;
    private final Set<MapSurface> materials;
    private final int[] sums;

    PathDetector(HexMapData data) {
        this.data = data;
        this.materials = findMaterials();
        this.sums = sumCandidates();
    }

    BitSet find() {
        BitSet paths = new BitSet(data.surfaces().length);
        BitSet visited = new BitSet(data.surfaces().length);
        for (int index = 0; index < data.surfaces().length; index++) {
            if (!visited.get(index) && isPart(index)) {
                List<Integer> columns = collect(index, visited);
                if (isPath(columns)) {
                    columns.forEach(paths::set);
                }
            }
            if (data.surfaces()[index] == MapSurface.PATH) {
                paths.set(index);
            }
        }
        return paths;
    }

    private boolean isCandidate(int index) {
        MapSurface surface = data.surfaces()[index];
        return surface != null && materials.contains(surface);
    }

    private Set<MapSurface> findMaterials() {
        Map<MapSurface, Integer> counts = new EnumMap<>(MapSurface.class);
        for (MapSurface surface : data.surfaces()) {
            if (surface != null && surface != MapSurface.WATER) {
                counts.merge(surface, 1, Integer::sum);
            }
        }
        int land = counts.values().stream().mapToInt(Integer::intValue).sum();
        Set<MapSurface> result = EnumSet.of(MapSurface.PATH);
        for (MapSurface surface : List.of(MapSurface.ROCK, MapSurface.DIRT)) {
            if (counts.getOrDefault(surface, 0) <= land * MAX_SHARE_OF_HEX) {
                result.add(surface);
            }
        }
        return result;
    }

    private boolean isPart(int index) {
        return isCandidate(index) && shareNearby(index) <= MAX_SHARE;
    }

    private List<Integer> collect(int start, BitSet visited) {
        List<Integer> columns = new ArrayList<>();
        Deque<Integer> open = new ArrayDeque<>(List.of(start));
        visited.set(start);
        while (!open.isEmpty()) {
            int index = open.pop();
            columns.add(index);
            int x = index % data.sizeX();
            int z = index / data.sizeX();
            for (int nextZ = Math.max(0, z - 1); nextZ <= Math.min(data.sizeZ() - 1, z + 1); nextZ++) {
                for (int nextX = Math.max(0, x - 1); nextX <= Math.min(data.sizeX() - 1, x + 1); nextX++) {
                    int next = nextZ * data.sizeX() + nextX;
                    if (!visited.get(next)
                            && isPart(next)
                            && Math.abs(data.heights()[next] - data.heights()[index]) <= 1) {
                        visited.set(next);
                        open.push(next);
                    }
                }
            }
        }
        return columns;
    }

    private boolean isPath(List<Integer> columns) {
        if (columns.size() < MIN_COLUMNS) {
            return false;
        }
        BitSet part = new BitSet(data.surfaces().length);
        columns.forEach(part::set);
        int minX = Integer.MAX_VALUE;
        int maxX = 0;
        int minZ = Integer.MAX_VALUE;
        int maxZ = 0;
        int border = 0;
        for (int index : columns) {
            int x = index % data.sizeX();
            int z = index / data.sizeX();
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
            border += (x == 0 || !part.get(index - 1)) ? 1 : 0;
            border += (x == data.sizeX() - 1 || !part.get(index + 1)) ? 1 : 0;
            border += (z == 0 || !part.get(index - data.sizeX())) ? 1 : 0;
            border += !part.get(index + data.sizeX()) ? 1 : 0;
        }
        double width = 2.0 * columns.size() / border;
        return Math.hypot(maxX - minX, maxZ - minZ) >= MIN_LENGTH && width <= MAX_WIDTH;
    }

    private double shareNearby(int index) {
        int x = index % data.sizeX();
        int z = index / data.sizeX();
        int fromX = Math.max(0, x - NEARBY);
        int fromZ = Math.max(0, z - NEARBY);
        int toX = Math.min(data.sizeX(), x + NEARBY + 1);
        int toZ = Math.min(data.sizeZ(), z + NEARBY + 1);
        int width = data.sizeX() + 1;
        int count = sums[toZ * width + toX]
                - sums[fromZ * width + toX]
                - sums[toZ * width + fromX]
                + sums[fromZ * width + fromX];
        return count / (double) ((toX - fromX) * (toZ - fromZ));
    }

    /** Candidates south-west of each column, to count them in a square at once. */
    private int[] sumCandidates() {
        int width = data.sizeX() + 1;
        int[] result = new int[width * (data.sizeZ() + 1)];
        for (int z = 0; z < data.sizeZ(); z++) {
            for (int x = 0; x < data.sizeX(); x++) {
                result[(z + 1) * width + x + 1] = (isCandidate(z * data.sizeX() + x) ? 1 : 0)
                        + result[z * width + x + 1]
                        + result[(z + 1) * width + x]
                        - result[z * width + x];
            }
        }
        return result;
    }
}
