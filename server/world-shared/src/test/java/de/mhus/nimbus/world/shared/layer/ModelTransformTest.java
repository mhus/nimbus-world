package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ModelTransformTest {

    @ParameterizedTest
    @CsvSource({"0, 12, 23, 90", "1, 7, 22, 0", "2, 8, 17, 270", "3, 13, 18, 180", "-1, 13, 18, 180"})
    void rotatesPositionAndDirectionBeforeMoving(int rotation, int x, int z, double yaw) {
        Block world = new ModelTransform(10, 5, 20, rotation).toWorld(block(2, 1, 3, 90));

        assertThat(world.getPosition()).isEqualTo(vector(x, 6, z));
        assertThat(world.getRotation().getY()).isEqualTo(yaw);
        assertThat(world.getRotation().getX()).isEqualTo(30);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void toLocalIsTheInverseOfToWorld(int rotation) {
        ModelTransform transform = new ModelTransform(-7, 3, 11, rotation);
        Block local = block(4, -2, 9, 180);

        assertThat(transform.toLocal(transform.toWorld(local))).isEqualTo(local);
    }

    @Test
    void keepsBlocksWithoutDirectionAndDoesNotChangeTheSource() {
        Block local =
                Block.builder().position(vector(1, 0, 0)).blockTypeId("n:s").build();

        Block world = new ModelTransform(0, 0, 0, 1).toWorld(local);

        assertThat(world.getRotation()).isNull();
        assertThat(world.getBlockTypeId()).isEqualTo("n:s");
        assertThat(local.getPosition()).isEqualTo(vector(1, 0, 0));
    }

    @Test
    void turnsTheDirectionOfAStatus() {
        BlockModifier open = BlockModifier.builder()
                .visibility(VisibilityModifier.builder()
                        .shape(1)
                        .rotation(RotationXY.builder().x(0).y(180).build())
                        .build())
                .build();
        Block local = block(1, 0, 0, 90);
        local.setModifiers(Map.of("open", open));

        VisibilityModifier turned = new ModelTransform(0, 0, 0, 1)
                .toWorld(local)
                .getModifiers()
                .get("open")
                .getVisibility();

        assertThat(turned.getRotation().getY()).isEqualTo(90);
        assertThat(turned.getShape()).isEqualTo(1);
        assertThat(open.getVisibility().getRotation().getY()).isEqualTo(180);
    }

    @Test
    void turnsTheSlopeOfABridge() {
        // Rises along x: the corners at x = 1 are higher
        Block local = Block.builder()
                .position(vector(0, 0, 0))
                .offsets(corners(0, 0.5f, 0.5f, 0))
                .build();

        // (x, z) goes to (-z, x), so it rises along z
        assertThat(new ModelTransform(0, 0, 0, 1).toWorld(local).getOffsets()).isEqualTo(corners(0, 0, 0.5f, 0.5f));
        assertThat(new ModelTransform(0, 0, 0, 2).toWorld(local).getOffsets()).isEqualTo(corners(0.5f, 0, 0, 0.5f));
        assertThat(new ModelTransform(0, 0, 0, 3).toWorld(local).getOffsets()).isEqualTo(corners(0.5f, 0.5f, 0, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void cornersStayAtTheSamePlaceOfTheModel(int rotation) {
        ModelTransform transform = new ModelTransform(0, 0, 0, rotation);
        List<Float> offsets = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            offsets.add(i / 32f);
        }
        Block local = Block.builder().position(vector(2, 0, 3)).offsets(offsets).build();

        Block world = transform.toWorld(local);

        assertThat(transform.toLocal(world).getOffsets()).isEqualTo(offsets);
        for (int corner = 0; corner < 8; corner++) {
            double[] before = corner(local, corner);
            double[] turned = turn(before, rotation);
            assertThat(IntStream.range(0, 8).mapToObj(i -> corner(world, i)))
                    .anySatisfy(place -> assertThat(place).containsExactly(turned, within(0.0001)));
        }
        double[] center = center(local);
        assertThat(center(world)).containsExactly(turn(center, rotation), within(0.0001));
    }

    @Test
    void leavesOffsetsToTheClientThatAreNoCornersOrTurnedWithTheBlock() {
        ModelTransform transform = new ModelTransform(0, 0, 0, 1);
        Block bush = Block.builder()
                .position(vector(0, 0, 0))
                .offsets(List.of(6f, 1f, 0.3f))
                .build();
        Block turned = block(0, 0, 0, 90);
        turned.setOffsets(corners(0, 0.5f, 0.5f, 0));

        assertThat(transform.toWorld(bush).getOffsets()).containsExactly(6f, 1f, 0.3f);
        assertThat(transform.toWorld(turned).getOffsets()).isEqualTo(turned.getOffsets());
    }

    /** Offsets that move the upper corners up, at (0,0), (1,0), (1,1) and (0,1) in x and z. */
    private static List<Float> corners(float... heights) {
        List<Float> offsets = new ArrayList<>(Collections.nCopies(12, 0f));
        for (float height : heights) {
            offsets.addAll(List.of(0f, height, 0f));
        }
        return offsets;
    }

    private static double[] corner(Block block, int corner) {
        int[] cornerX = {0, 1, 1, 0};
        int[] cornerZ = {0, 0, 1, 1};
        return place(block, corner * 3, cornerX[corner % 4], corner / 4, cornerZ[corner % 4]);
    }

    private static double[] center(Block block) {
        return place(block, 24, 0, 0, 0);
    }

    private static double[] place(Block block, int index, int x, int y, int z) {
        return new double[] {
            block.getPosition().getX() + x + block.getOffsets().get(index),
            block.getPosition().getY() + y + block.getOffsets().get(index + 1),
            block.getPosition().getZ() + z + block.getOffsets().get(index + 2)
        };
    }

    /** Blocks turn around the middle of the one at the origin. */
    private static double[] turn(double[] place, int steps) {
        double x = place[0] - 0.5;
        double z = place[2] - 0.5;
        for (int step = 0; step < steps; step++) {
            double before = x;
            x = -z;
            z = before;
        }
        return new double[] {x + 0.5, place[1], z + 0.5};
    }

    private static Block block(int x, int y, int z, double yaw) {
        return Block.builder()
                .position(vector(x, y, z))
                .blockTypeId("n:stairs")
                .rotation(RotationXY.builder().x(30).y(yaw).build())
                .build();
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
