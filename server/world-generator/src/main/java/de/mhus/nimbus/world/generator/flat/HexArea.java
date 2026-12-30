package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;

/** The hex of a flat, in coordinates of the flat. */
public record HexArea(int mountX, int mountZ, int centerX, int centerZ, int gridSize) {

    /** Counterclockwise, starting in the east. */
    private static final WHexGrid.EDGE[] SIDES = {
        WHexGrid.EDGE.EAST,
        WHexGrid.EDGE.NORTH_EAST,
        WHexGrid.EDGE.NORTH_WEST,
        WHexGrid.EDGE.WEST,
        WHexGrid.EDGE.SOUTH_WEST,
        WHexGrid.EDGE.SOUTH_EAST
    };

    public static HexArea of(WFlat flat, WWorld world) {
        int gridSize = world.getPublicData().getHexGridSize();
        int[] center = HexMathUtil.hexToCartesian(flat.getHexGrid(), gridSize);
        return new HexArea(
                flat.getMountX(), flat.getMountZ(), center[0], center[1], gridSize + FlatCreateService.HEX_BORDER);
    }

    public boolean contains(int x, int z) {
        return HexMathUtil.isPointInHex(mountX + x, mountZ + z, centerX, centerZ, gridSize);
    }

    /** The side a column is closest to. */
    public WHexGrid.EDGE sideOf(int x, int z) {
        double angle = Math.toDegrees(Math.atan2(mountZ + z - centerZ, mountX + x - centerX));
        return SIDES[Math.floorMod(Math.round(angle / 60), SIDES.length)];
    }

    /**
     * @param sides names separated by commas, all sides if empty
     * @throws IllegalArgumentException if a name is unknown
     */
    public static Set<WHexGrid.EDGE> parseSides(String sides) {
        if (StringUtils.isBlank(sides)) {
            return EnumSet.allOf(WHexGrid.EDGE.class);
        }
        return Arrays.stream(sides.split(","))
                .map(name -> name.trim().toUpperCase(Locale.ROOT).replace('-', '_'))
                .map(name -> Arrays.stream(SIDES)
                        .filter(side -> side.name().equals(name))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Unknown side: " + name + ". Available: "
                                + Arrays.stream(SIDES).map(Enum::name).collect(Collectors.joining(", ")))))
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(WHexGrid.EDGE.class)));
    }
}
