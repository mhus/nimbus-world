package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;

/** Continues the terrain behind the edge of a hex up to the edge, e.g. to remove a wall or a trench there. */
@RequiredArgsConstructor
public class HexEdgeReset {

    private final WFlat flat;
    private final HexArea hex;

    private record Column(int x, int z) {}

    /** @param width width of the strip along the edge that is replaced */
    public void reset(int width, Set<WHexGrid.EDGE> sides) {
        List<List<Column>> rows = findRows(width, sides);
        double[] levels = new double[flat.getSizeX() * flat.getSizeZ()];
        for (int index = 0; index < levels.length; index++) {
            levels[index] = flat.getLevel(index % flat.getSizeX(), index / flat.getSizeX());
        }
        boolean[] open = new boolean[levels.length];
        rows.forEach(row -> row.forEach(column -> open[index(column.x(), column.z())] = true));
        // From the inside to the edge, each row continues the one before
        for (List<Column> row : rows.reversed()) {
            for (Column column : row) {
                levels[index(column.x(), column.z())] = average(column, levels, open);
            }
            row.forEach(column -> open[index(column.x(), column.z())] = false);
        }
        rows.forEach(row -> row.forEach(column ->
                flat.setLevel(column.x(), column.z(), (int) Math.round(levels[index(column.x(), column.z())]))));
    }

    /** Columns of the hex by their distance to the edge. */
    private List<List<Column>> findRows(int width, Set<WHexGrid.EDGE> sides) {
        boolean[] found = new boolean[flat.getSizeX() * flat.getSizeZ()];
        List<Column> row = new ArrayList<>();
        for (int x = 0; x < flat.getSizeX(); x++) {
            for (int z = 0; z < flat.getSizeZ(); z++) {
                if (hex.contains(x, z) && sides.contains(hex.sideOf(x, z)) && isAtEdge(x, z)) {
                    found[index(x, z)] = true;
                    row.add(new Column(x, z));
                }
            }
        }
        List<List<Column>> rows = new ArrayList<>();
        while (rows.size() < width && !row.isEmpty()) {
            rows.add(row);
            List<Column> next = new ArrayList<>();
            for (Column column : row) {
                for (int x = column.x() - 1; x <= column.x() + 1; x++) {
                    for (int z = column.z() - 1; z <= column.z() + 1; z++) {
                        if (hex.contains(x, z) && !found[index(x, z)]) {
                            found[index(x, z)] = true;
                            next.add(new Column(x, z));
                        }
                    }
                }
            }
            row = next;
        }
        return rows;
    }

    private boolean isAtEdge(int x, int z) {
        return !hex.contains(x - 1, z) || !hex.contains(x + 1, z) || !hex.contains(x, z - 1) || !hex.contains(x, z + 1);
    }

    /** Average of the columns around that are already known, the old level if there are none. */
    private double average(Column column, double[] levels, boolean[] open) {
        double sum = 0;
        int count = 0;
        for (int x = column.x() - 1; x <= column.x() + 1; x++) {
            for (int z = column.z() - 1; z <= column.z() + 1; z++) {
                if (hex.contains(x, z) && !open[index(x, z)]) {
                    sum += levels[index(x, z)];
                    count++;
                }
            }
        }
        return count == 0 ? levels[index(column.x(), column.z())] : sum / count;
    }

    private int index(int x, int z) {
        return x + z * flat.getSizeX();
    }
}
