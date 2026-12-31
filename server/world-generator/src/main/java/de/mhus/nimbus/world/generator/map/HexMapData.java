package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.world.shared.util.HexMathUtil;
import java.util.BitSet;
import java.util.List;

/**
 * What is seen from above in the columns of a hex. Rows start in the south, like the coordinates of the world.
 *
 * @param surfaces   ground by column, null outside of the hex and where nothing is
 * @param heights    height of the ground
 * @param water      blocks of water above the ground
 * @param freshWater columns with water that is not the sea
 * @param structures height of buildings above the ground, 0 without one
 * @param decks      columns with something thin of a building that has air below, e.g. a bridge
 */
record HexMapData(
        int minX,
        int minZ,
        int sizeX,
        int sizeZ,
        MapSurface[] surfaces,
        int[] heights,
        int[] water,
        BitSet freshWater,
        int[] structures,
        BitSet decks,
        List<Tree> trees) {

    /** Position of the trunk in the world. */
    record Tree(double x, double z, boolean conifer) {}

    static HexMapData empty(int centerX, int centerZ, int gridSize, List<Tree> trees) {
        int sizeX = HexMathUtil.getGridWidth(gridSize);
        int columns = sizeX * gridSize;
        return new HexMapData(
                centerX - sizeX / 2,
                centerZ - gridSize / 2,
                sizeX,
                gridSize,
                new MapSurface[columns],
                new int[columns],
                new int[columns],
                new BitSet(columns),
                new int[columns],
                new BitSet(columns),
                trees);
    }

    boolean contains(int x, int z) {
        return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ;
    }

    int index(int x, int z) {
        return (z - minZ) * sizeX + x - minX;
    }
}
