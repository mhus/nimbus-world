package de.mhus.nimbus.world.generator.flat.manipulator;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.world.generator.flat.FlatMaterialService;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WarpManipulatorTest {

    private static final int SIZE = 200;
    private static final int COAST = 100;
    private static final Map<String, String> PARAMETERS = Map.of("amount", "25", "scale", "60", "seed", "5");

    private final WarpManipulator manipulator = new WarpManipulator();

    @Test
    void aStraightCoastWindsAndBothSidesFitTogether() {
        // The coast is the border of two hexes, each flat only owns the columns of its side
        WFlat land = flat(true);
        WFlat sea = flat(false);

        manipulator.manipulate(land, 0, 0, SIZE, SIZE, PARAMETERS);
        manipulator.manipulate(sea, 0, 0, SIZE, SIZE, PARAMETERS);

        TreeSet<Integer> coast = new TreeSet<>();
        for (int z = 30; z < SIZE - 30; z++) {
            int x = 30;
            while (x < SIZE - 1 && (x < COAST ? land : sea).getLevel(x, z) > 50) {
                x++;
            }
            coast.add(x);
        }
        assertThat(coast.first()).isBetween(COAST - 25, COAST - 5);
        assertThat(coast.last()).isBetween(COAST + 5, COAST + 25);
        assertThat(coast.last() - coast.first()).isGreaterThan(15);
        // Land that came from the other side
        assertThat(sea.getColumn(COAST, 100) == FlatMaterialService.SAND).isEqualTo(sea.getLevel(COAST, 100) <= 50);
        // Columns of the neighbor stay
        assertThat(land.isColumnSet(COAST + 1, 100)).isFalse();
        assertThat(land.getLevel(COAST + 1, 100)).isEqualTo(30);
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "2", "3", "4", "5", "6"})
    void largeShiftsOfNeighborHexesFitTogether(String seed) {
        // The ground rises to the east, both flats only know 15 columns beyond their own ones
        WFlat west = hexFlat(0);
        WFlat east = hexFlat(70);
        Map<String, String> parameters = Map.of("amount", "60", "scale", "200", "seed", seed);

        manipulator.manipulate(west, 0, 0, 100, 100, parameters);
        manipulator.manipulate(east, 0, 0, 100, 100, parameters);

        for (int z = 15; z < 85; z++) {
            int last = west.getLevel(84, z);
            int first = east.getLevel(15, z);
            assertThat(Math.abs(first - last)).as("step at %d", z).isLessThanOrEqualTo(3);
        }
    }

    private static WFlat hexFlat(int mountX) {
        WFlat flat = WFlat.builder()
                .seaLevel(10)
                .borderProtected(false)
                .mountX(mountX)
                .hexGrid(HexVector2.builder().q(0).r(0).build())
                .build();
        flat.initWithSize(100, 100);
        for (int x = 0; x < 100; x++) {
            for (int z = 0; z < 100; z++) {
                flat.setLevel(x, z, 30 + mountX + x);
                if (x >= 15 && x < 85 && z >= 15 && z < 85) {
                    flat.setColumn(x, z, FlatMaterialService.GRASS);
                }
            }
        }
        return flat;
    }

    @Test
    void lakesStayWhereTheyAre() {
        WFlat flat = flat(true);
        flat.setLevel(50, 50, 40);
        flat.setExtraBlock(50, 41, 50, "n:w");

        manipulator.manipulate(flat, 0, 0, SIZE, SIZE, PARAMETERS);

        assertThat(flat.getLevel(50, 50)).isEqualTo(40);
        assertThat(flat.getExtraBlock(50, 41, 50)).isEqualTo("n:w");
    }

    private static WFlat flat(boolean ownsLand) {
        WFlat flat = WFlat.builder().seaLevel(50).borderProtected(false).build();
        flat.initWithSize(SIZE, SIZE);
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                boolean land = x < COAST;
                flat.setLevel(x, z, land ? 60 : 30);
                if (land == ownsLand) {
                    flat.setColumn(x, z, land ? FlatMaterialService.GRASS : FlatMaterialService.SAND);
                }
            }
        }
        return flat;
    }
}
