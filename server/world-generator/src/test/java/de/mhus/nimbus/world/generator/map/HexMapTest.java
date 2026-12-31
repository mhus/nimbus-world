package de.mhus.nimbus.world.generator.map;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.WChunkInfo;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A hex of 100 blocks around 0,0 with ground at height 10. */
class HexMapTest {

    private static final int GRID = 100;
    private static final int GROUND = 10;
    private static final int NO_GROUND = 300;

    private final Map<String, int[]> heights = new HashMap<>();
    private final Map<Vector3Int, Block> blocks = new HashMap<>();
    private final Map<String, String> layers = new HashMap<>();
    private final Map<String, String> groups = new HashMap<>();
    private final Set<GroundColumn> hidden = new HashSet<>();

    HexMapTest() {
        for (int x = -50; x <= 50; x++) {
            for (int z = -50; z <= 50; z++) {
                heights.put(x + "," + z, new int[] {GROUND, -1});
                put(x, GROUND, z, "n:g", "ground");
            }
        }
    }

    @Test
    void outsideOfTheHexIsTransparentAndNorthIsAtTheTop() {
        building(-3, 20);
        BufferedImage image = new HexMapPainter(read(), null).paint();

        int scale = HexMapPainter.SCALE;
        assertThat(image.getHeight()).isEqualTo(GRID * scale);
        assertThat(image.getRGB(0, 0) >>> 24).isZero();
        assertThat(image.getRGB(image.getWidth() / 2, image.getHeight() / 2) >>> 24)
                .isEqualTo(255);
        assertThat(isRed(image, 0, 23)).isTrue();
        assertThat(isRed(image, 0, -23)).isFalse();
    }

    @Test
    void buildingsAreFoundByTheirLayer() {
        building(0, 0);
        building(20, 0);

        assertThat(new HexMapPainter(read(), null).content().buildings()).isEqualTo(2);
    }

    @Test
    void aBuildingIsFoundIfTheChunkTakesItsRoofForTheGround() {
        building(0, 0);
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                blocks.remove(Vector3Int.builder().x(x).y(GROUND).z(z).build());
                put(x, GROUND - 1, z, "n:g", "ground");
                heights.put(x + "," + z, new int[] {GROUND + 5, -1});
            }
        }
        HexMapData data = read();

        assertThat(new HexMapPainter(data, null).content().buildings()).isOne();
        assertThat(data.heights()[data.index(3, 3)]).isEqualTo(GROUND - 1);
    }

    @Test
    void aHiddenBuildingLeavesNoTrace() {
        building(0, 0);
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                hidden.add(new GroundColumn(x, z));
            }
        }
        HexMapData data = read();

        assertThat(new HexMapPainter(data, null).content().buildings()).isZero();
        assertThat(data.surfaces()[data.index(3, 3)]).isEqualTo(MapSurface.GRASS);
    }

    @Test
    void onlyHighPlantsAreTrees() {
        for (int y = 1; y <= 6; y++) {
            put(5, GROUND + y, 5, "n:log", "flora");
            groups.put("5," + (GROUND + y) + ",5", "gf_0_0_spruce_tree_1");
        }
        put(8, GROUND + 1, 8, "n:flower", "flora");
        groups.put("8," + (GROUND + 1) + ",8", "gf_0_0_daisy_2");

        assertThat(read().trees()).containsExactly(new HexMapData.Tree(5.5, 5.5, true));
    }

    @Test
    void freshWaterIsARiverButTheSeaIsNot() {
        for (int z = -50; z <= 50; z++) {
            water(-10, z, "n:w");
            water(-9, z, "n:w");
            water(30, z, "n:o");
        }
        HexMapData data = read();

        assertThat(data.freshWater().get(data.index(-10, 0))).isTrue();
        assertThat(data.freshWater().get(data.index(30, 0))).isFalse();
        assertThat(data.surfaces()[data.index(30, 0)]).isEqualTo(MapSurface.WATER);

        BufferedImage image = new HexMapPainter(data, null).paint();
        assertThat(blueOver(image, -9, 0)).isPositive();
        assertThat(blueOver(image, 0, 0)).isNegative();
    }

    @Test
    void aBridgeIsAPathOverTheWaterAndNoBuilding() {
        for (int z = -50; z <= 50; z++) {
            for (int x = -4; x <= 4; x++) {
                water(x, z, "n:w");
            }
        }
        for (int x = -10; x <= 10; x++) {
            for (int z = 0; z < 5; z++) {
                boolean pillar = x % 6 == 0 && (z == 0 || z == 4);
                for (int y = pillar ? 1 : 6; y <= 6; y++) {
                    put(x, GROUND + y, z, "n:planks", "structures");
                }
            }
        }
        HexMapData data = read();
        HexMapPainter painter = new HexMapPainter(data, null);

        assertThat(painter.content().buildings()).isZero();
        assertThat(painter.content().pathColumns()).isEqualTo(21 * 5);
        BufferedImage image = painter.paint();
        assertThat(colorAt(image, 0, 2) & 0xFFFFFF).isEqualTo(MapSurface.PATH.getColor());
        assertThat(blueOver(image, 0, 20)).isPositive();
    }

    @Test
    void aNarrowStripIsAPathAndAWideAreaIsNot() {
        for (int x = -30; x <= 30; x++) {
            for (int z = 0; z < 3; z++) {
                put(x, GROUND, z, "n:d", "ground");
            }
        }
        HexMapData strip = read();
        assertThat(new PathDetector(strip).find().get(strip.index(0, 1))).isTrue();

        for (int x = -20; x <= 20; x++) {
            for (int z = -30; z < 30; z++) {
                put(x, GROUND, z, "n:d", "ground");
            }
        }
        HexMapData area = read();
        assertThat(new PathDetector(area).find().get(area.index(0, 1))).isFalse();
    }

    @Test
    void columnsWithoutGroundStayEmpty() {
        heights.put("4,4", new int[] {NO_GROUND, -1});
        HexMapData data = read();

        assertThat(data.surfaces()[data.index(4, 4)]).isNull();
        assertThat(data.surfaces()[data.index(5, 4)]).isEqualTo(MapSurface.GRASS);
    }

    /** 7 x 7 with a floor in the ground and walls of 5 blocks. */
    private void building(int fromX, int fromZ) {
        for (int x = fromX; x < fromX + 7; x++) {
            for (int z = fromZ; z < fromZ + 7; z++) {
                for (int y = 0; y <= 5; y++) {
                    put(x, GROUND + y, z, "n:brick", "structures");
                }
            }
        }
    }

    private void water(int x, int z, String block) {
        heights.put(x + "," + z, new int[] {GROUND, GROUND + 2});
        put(x, GROUND + 1, z, block, "ground");
        put(x, GROUND + 2, z, block, "ground");
    }

    private void put(int x, int y, int z, String type, String layer) {
        Vector3Int position = Vector3Int.builder().x(x).y(y).z(z).build();
        blocks.put(
                position, Block.builder().position(position).blockTypeId(type).build());
        layers.put(x + "," + y + "," + z, layer);
    }

    private HexMapData read() {
        ChunkData chunk = new ChunkData();
        chunk.setBlocks(new ArrayList<>(blocks.values()));
        chunk.setHeightData(heights);
        WChunkInfo info =
                WChunkInfo.builder().blockLayers(layers).blockGroups(groups).build();
        HexMapReader reader = new HexMapReader(0, 0, GRID, NO_GROUND, Set.of("structures"), hidden);
        reader.read(chunk, info);
        return reader.finish();
    }

    private static boolean isRed(BufferedImage image, int x, int z) {
        int color = colorAt(image, x, z);
        return (color >> 16 & 0xFF) > (color >> 8 & 0xFF) + 40;
    }

    private static int blueOver(BufferedImage image, int x, int z) {
        int color = colorAt(image, x, z);
        return (color & 0xFF) - (color >> 8 & 0xFF);
    }

    private static int colorAt(BufferedImage image, int x, int z) {
        int scale = HexMapPainter.SCALE;
        return image.getRGB(image.getWidth() / 2 + x * scale + 1, image.getHeight() - ((z + GRID / 2) * scale) - 2);
    }
}
