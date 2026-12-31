package de.mhus.nimbus.world.generator.flat.manipulator;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.world.generator.flat.FlatMaterialService;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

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
