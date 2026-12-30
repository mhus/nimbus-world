package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.WWorld;

/** Decides for columns of a flat whether they belong to its hex, in coordinates of the flat. */
record HexArea(int mountX, int mountZ, int centerX, int centerZ, int gridSize) {

    static HexArea of(WFlat flat, WWorld world) {
        int gridSize = world.getPublicData().getHexGridSize();
        int[] center = HexMathUtil.hexToCartesian(flat.getHexGrid(), gridSize);
        return new HexArea(
                flat.getMountX(), flat.getMountZ(), center[0], center[1], gridSize + FlatCreateService.HEX_BORDER);
    }

    boolean contains(int x, int z) {
        return HexMathUtil.isPointInHex(mountX + x, mountZ + z, centerX, centerZ, gridSize);
    }
}
