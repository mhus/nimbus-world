package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import java.util.Map;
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
