package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import java.util.Arrays;
import java.util.Set;

/**
 * Limits a change of the heights to some sides of a hex. It runs out towards the other sides, so that no new steps to
 * their neighbors arise at the corners.
 */
public class HexSideMask {

    /** Distance to the other sides over which the change runs out. */
    private static final int FADE = 20;

    private final WFlat flat;
    private final HexArea hex;
    private final Set<WHexGrid.EDGE> sides;
    private final byte[] before;

    /** Create it before the change. */
    public HexSideMask(WFlat flat, HexArea hex, Set<WHexGrid.EDGE> sides) {
        this.flat = flat;
        this.hex = hex;
        this.sides = sides;
        this.before = flat.getLevels().clone();
    }

    /** Mix the heights with those before the change. */
    public void apply() {
        double[] distances = findDistances();
        for (int index = 0; index < distances.length; index++) {
            if (distances[index] < FADE) {
                double t = distances[index] / FADE;
                double share = t * t * (3 - 2 * t);
                int x = index % flat.getSizeX();
                int z = index / flat.getSizeX();
                int old = Byte.toUnsignedInt(before[index]);
                flat.setLevel(x, z, (int) Math.round(old + (flat.getLevel(x, z) - old) * share));
            }
        }
    }

    /** Distance of the columns to the edges of the other sides, FADE if they are further away. */
    private double[] findDistances() {
        double[] distances = new double[before.length];
        Arrays.fill(distances, FADE);
        for (int x = 0; x < flat.getSizeX(); x++) {
            for (int z = 0; z < flat.getSizeZ(); z++) {
                if (hex.contains(x, z) && isAtOtherSide(x, z)) {
                    reduceAround(distances, x, z);
                }
            }
        }
        return distances;
    }

    private void reduceAround(double[] distances, int edgeX, int edgeZ) {
        for (int x = Math.max(0, edgeX - FADE); x <= Math.min(flat.getSizeX() - 1, edgeX + FADE); x++) {
            for (int z = Math.max(0, edgeZ - FADE); z <= Math.min(flat.getSizeZ() - 1, edgeZ + FADE); z++) {
                int index = x + z * flat.getSizeX();
                distances[index] = Math.min(distances[index], Math.hypot(x - edgeX, z - edgeZ));
            }
        }
    }

    private boolean isAtOtherSide(int x, int z) {
        return isOther(x - 1, z) || isOther(x + 1, z) || isOther(x, z - 1) || isOther(x, z + 1);
    }

    private boolean isOther(int x, int z) {
        return !hex.contains(x, z) && !sides.contains(hex.sideOf(x, z));
    }
}
