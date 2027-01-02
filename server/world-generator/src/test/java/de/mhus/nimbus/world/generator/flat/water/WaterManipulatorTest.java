package de.mhus.nimbus.world.generator.flat.water;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntBinaryOperator;
import org.junit.jupiter.api.Test;

class WaterManipulatorTest {

    private static final int SEA = 50;
    private static final int GRASS = 1;
    private static final int SIZE = 120;
    private static final int MOUNT = 1000;
    private static final int[][] NEIGHBORS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final RiverManipulator river = new RiverManipulator();
    private final LakeManipulator lake = new LakeManipulator();
    private final SwampManipulator swamp = new SwampManipulator();

    private static WFlat flat(int mountX, IntBinaryOperator ground) {
        WFlat flat = WFlat.builder()
                .worldId("earth:town")
                .flatId("test")
                .mountX(mountX)
                .mountZ(MOUNT)
                .seaLevel(SEA)
                .seaBlockId("n:o")
                .borderProtected(false)
                .build();
        flat.initWithSize(SIZE, SIZE);
        flat.setMaterial(
                GRASS,
                WFlat.MaterialDefinition.builder()
                        .blockDef("n:g")
                        .hasOcean(true)
                        .build());
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                flat.setLevel(x, z, ground.applyAsInt(mountX + x, MOUNT + z));
                flat.setColumn(x, z, GRASS);
            }
        }
        return flat;
    }

    private static Map<String, String> run(FlatManipulator operation, WFlat flat, Map<String, String> parameters) {
        Map<String, String> complete = operation.complete(flat, new HashMap<>(parameters));
        operation.manipulate(flat, 0, 0, SIZE, SIZE, complete);
        return complete;
    }

    /** Beside water there is ground or other water at least as high, or water that is lower because it flows there. */
    private static void assertThatNothingRunsOut(WFlat flat) {
        FlatWater water = new FlatWater(flat);
        for (int z = 1; z < SIZE - 1; z++) {
            for (int x = 1; x < SIZE - 1; x++) {
                int surface = water.surfaceAt(x, z);
                if (surface == FlatWater.NONE) {
                    continue;
                }
                assertThat(flat.getLevel(x, z)).isLessThan(surface);
                for (int[] neighbor : NEIGHBORS) {
                    if (water.surfaceAt(x + neighbor[0], z + neighbor[1]) == FlatWater.NONE) {
                        assertThat(flat.getLevel(x + neighbor[0], z + neighbor[1]))
                                .as("bank at %d;%d beside %d;%d", x + neighbor[0], z + neighbor[1], x, z)
                                .isGreaterThanOrEqualTo(surface);
                    }
                }
            }
        }
    }

    private static int countWater(WFlat flat) {
        FlatWater water = new FlatWater(flat);
        int count = 0;
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                count += water.surfaceAt(x, z) == FlatWater.NONE ? 0 : 1;
            }
        }
        return count;
    }

    private static int surfaceAt(WFlat flat, int worldX, int worldZ) {
        return new FlatWater(flat).surfaceAt(worldX - flat.getMountX(), worldZ - flat.getMountZ());
    }

    @Test
    void riverFollowsTheGroundDownhill() {
        WFlat flat = flat(MOUNT, (x, z) -> 90 - (x - MOUNT) / 6 + (int) Math.round(2 * Math.sin(z / 9.0)));

        Map<String, String> used = run(river, flat, Map.of("points", "1010;1060 1110;1050", "seed", "7"));

        assertThatNothingRunsOut(flat);
        int source = surfaceAt(flat, 1010, 1060);
        int mouth = surfaceAt(flat, 1110, 1050);
        assertThat(source).isBetween(83, 91);
        assertThat(mouth).isBetween(66, 74);
        assertThat(used).containsEntry("points", "1010;1060;" + source + " 1110;1050;" + mouth);
        assertThat(flat.getMaterial(flat.getColumn(60, 0)).getBlockDef()).isEqualTo("n:g");
    }

    @Test
    void riverJoinsTheSeaAtItsHeight() {
        WFlat flat = flat(MOUNT, (x, z) -> 75 - (x - MOUNT) / 3);

        run(river, flat, Map.of("points", "1010;1060 1110;1060", "seed", "3"));

        assertThatNothingRunsOut(flat);
        assertThat(surfaceAt(flat, 1110, 1060)).isEqualTo(SEA);
        assertThat(flat.getExtraBlocks().keySet()).noneMatch(key -> key.endsWith("/" + SEA));
        // Deeper than the bed of the river
        assertThat(flat.getLevel(118, 60)).isEqualTo(75 - 118 / 3);
    }

    @Test
    void riverContinuesInTheNextHexWithTheResultOfTheFirst() {
        IntBinaryOperator ground = (x, z) -> 95 - (x - MOUNT) / 8 + (x + z) % 2;
        WFlat west = flat(MOUNT, ground);
        WFlat east = flat(MOUNT + SIZE - 20, ground);

        Map<String, String> first = run(river, west, Map.of("points", "1010;1060 1110;1050 1190;1070", "seed", "11"));
        Map<String, String> second = run(river, east, first);

        for (int z = 1040; z < 1070; z++) {
            assertThat(surfaceAt(east, 1108, z)).isEqualTo(surfaceAt(west, 1108, z));
        }
        assertThat(second.get("points")).startsWith(first.get("points").substring(0, 25));
        assertThatNothingRunsOut(east);
    }

    @Test
    void riverDoesNotFlowUphill() {
        WFlat flat = flat(MOUNT, (x, z) -> x > 1080 ? 90 : 70);

        assertThatThrownBy(() -> run(river, flat, Map.of("points", "1010;1060 1110;1060")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxCut");
        assertThatThrownBy(() -> run(river, flat, Map.of("points", "1010;1060;60 1110;1060;61")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("uphill");
        assertThatThrownBy(() -> run(river, flat, Map.of("points", "1010;1060")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void riverFallsDownACliffWithoutDiggingIntoIt() {
        WFlat flat = flat(MOUNT, (x, z) -> x < 1060 ? 120 : 70);

        run(river, flat, Map.of("points", "1010;1060 1110;1060", "curves", "0", "maxCut", "4"));

        assertThat(surfaceAt(flat, 1050, 1060)).isEqualTo(119);
        assertThat(surfaceAt(flat, 1070, 1060)).isEqualTo(69);
        // The water falls down in front of the rock
        for (int y = 69; y <= 119; y++) {
            assertThat(flat.getExtraBlock(60, y, 60)).startsWith("n:w");
        }
        assertThat(flat.getExtraBlock(62, 70, 60)).isNull();
    }

    @Test
    void riverLeavesColumnsOfNeighborsAndPaths() {
        WFlat flat = flat(MOUNT, (x, z) -> 70);
        for (int z = 0; z < SIZE; z++) {
            flat.setColumn(50, z, WFlat.MATERIAL_NOT_SET);
        }

        run(river, flat, Map.of("points", "1010;1060 1110;1060"));

        for (int z = 0; z < SIZE; z++) {
            assertThat(flat.getLevel(50, z)).isEqualTo(70);
            assertThat(new FlatWater(flat).surfaceAt(50, z)).isEqualTo(FlatWater.NONE);
        }
    }

    @Test
    void riverFlowsIntoALake() {
        WFlat flat = flat(MOUNT, (x, z) -> 80 - (x - MOUNT) / 10);
        run(lake, flat, Map.of("center", "1090;1060", "sizeX", "36", "seed", "5"));
        int level = surfaceAt(flat, 1090, 1060);

        run(river, flat, Map.of("points", "1010;1060 1090;1060", "seed", "5"));

        assertThat(surfaceAt(flat, 1090, 1060)).isEqualTo(level);
        assertThatNothingRunsOut(flat);
    }

    @Test
    void lakeStandsBelowItsShore() {
        WFlat flat = flat(MOUNT, (x, z) -> 80 + (int) Math.round(2 * Math.sin(x / 7.0)));

        Map<String, String> used =
                run(lake, flat, Map.of("center", "1060;1060", "sizeX", "50", "sizeZ", "30", "depth", "6", "seed", "2"));

        assertThatNothingRunsOut(flat);
        int level = Integer.parseInt(used.get("level"));
        assertThat(level).isBetween(77, 81);
        assertThat(surfaceAt(flat, 1060, 1060)).isEqualTo(level);
        assertThat(flat.getLevel(60, 60)).isEqualTo(level - 6);
        assertThat(countWater(flat)).isBetween(700, 1700);
    }

    @Test
    void lakeOnASlopeIsRefused() {
        WFlat flat = flat(MOUNT, (x, z) -> 60 + (x - MOUNT));

        assertThatThrownBy(() -> run(lake, flat, Map.of("center", "1060;1060", "sizeX", "50")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run(lake, flat, Map.of("center", "5000;1060")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not in this hex");
    }

    @Test
    void swampHasPoolsAndKeepsTheGroundAround() {
        WFlat flat = flat(MOUNT, (x, z) -> 70 + (int) Math.round(1.5 * Math.sin(x / 11.0) * Math.cos(z / 8.0)));

        run(swamp, flat, Map.of("center", "1060;1060", "sizeX", "90", "water", "0.4", "seed", "9"));

        assertThatNothingRunsOut(flat);
        assertThat(countWater(flat)).isBetween(800, 2600);
        assertThat(flat.getLevel(2, 2)).isBetween(68, 72);
        assertThat(flat.getColumn(2, 2)).isEqualTo(GRASS);
    }

    @Test
    void aRiverThatIsMuchTooLongIsRefused() {
        assertThatThrownBy(() -> river.findArea(Map.of("points", "0;0 2000000000;0")))
                .hasMessageContaining("2000000000 blocks long");
    }

    @Test
    void newWaterReplacesTheOldOneOfItsColumns() {
        WFlat flat = flat(MOUNT, (x, z) -> 80);
        flat.setExtraBlock(60, 90, 60, "n:w");
        flat.setExtraBlock(60, 91, 60, "n:lantern");
        flat.setExtraBlock(5, 90, 5, "n:w");
        WaterBed bed = new WaterBed(flat, new FlatWater(flat), new WaterBed.Limits(3, 50, 50));
        bed.addWater(60, 60, 0, 79, 2);

        bed.apply(GRASS, null);

        assertThat(flat.getExtraBlock(60, 79, 60)).isEqualTo("n:w");
        assertThat(flat.getExtraBlock(60, 90, 60)).isNull();
        assertThat(flat.getExtraBlock(60, 91, 60)).isEqualTo("n:lantern");
        assertThat(flat.getExtraBlock(5, 90, 5)).isEqualTo("n:w");
    }

    @Test
    void aLargeLakeIsDugInAShortTime() {
        WFlat flat = WFlat.builder().seaLevel(SEA).borderProtected(false).build();
        flat.initWithSize(300, 300);
        WaterBed bed = new WaterBed(flat, new FlatWater(flat), new WaterBed.Limits(3, 50, 50));
        for (int z = 0; z < 300; z++) {
            for (int x = 0; x < 300; x++) {
                flat.setLevel(x, z, 80);
                flat.setColumn(x, z, GRASS);
                bed.addWater(x, z, 0, 79, 2);
            }
        }

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> bed.apply(GRASS, null));

        assertThat(flat.getExtraBlocks()).hasSize(300 * 300);
    }

    @Test
    void invalidValuesAreRefused() {
        WFlat flat = flat(MOUNT, (x, z) -> 70);

        assertThatThrownBy(() -> run(lake, flat, Map.of("center", "1060;1060", "depth", "deep")))
                .hasMessageContaining("depth");
        assertThatThrownBy(() -> run(lake, flat, Map.of("center", "1060"))).hasMessageContaining("center");
        assertThatThrownBy(() -> run(swamp, flat, Map.of("center", "1060;1060", "water", "2")))
                .hasMessageContaining("water");
        assertThatThrownBy(() -> run(lake, flat, Map.of("center", "1060;1060", "level", "10")))
                .hasMessageContaining("level");
    }
}
