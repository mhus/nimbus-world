package de.mhus.nimbus.world.generator.blocks.painter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CubeCornerShifterTest {

    private final WBlockTypeService blockTypeService = mock(WBlockTypeService.class);
    private final CubeCornerShifter shifter = new CubeCornerShifter(blockTypeService);
    private CubeCornerShifter.Drawing drawing = shifter.newDrawing();

    @BeforeEach
    void setUp() {
        WBlockType wall = blockType(Shape.CUBE);
        WBlockType stairs = blockType(Shape.STAIR);
        when(blockTypeService.findByBlockId(any(), eq("wall"))).thenReturn(Optional.of(wall));
        when(blockTypeService.findByBlockId(any(), eq("stairs"))).thenReturn(Optional.of(stairs));
    }

    @Test
    void neighborsMoveTheirSharedCornersAlike() {
        List<Float> block = shifted("wall", 5, -3, 7);
        List<Float> east = shifted("wall", 6, -3, 7);
        List<Float> above = shifted("wall", 5, -2, 7);

        assertThat(block).hasSize(24).doesNotHaveDuplicates();
        // Right corners of the block are the left ones of the next: 1-0, 2-3, 5-4, 6-7
        assertThat(corner(block, 1)).isEqualTo(corner(east, 0));
        assertThat(corner(block, 2)).isEqualTo(corner(east, 3));
        assertThat(corner(block, 5)).isEqualTo(corner(east, 4));
        assertThat(corner(block, 6)).isEqualTo(corner(east, 7));
        for (int i = 0; i < 4; i++) {
            assertThat(corner(block, 4 + i)).isEqualTo(corner(above, i));
        }
    }

    @Test
    void otherShapesStayAsTheyAre() {
        assertThat(shifted("stairs", 0, 0, 0)).isNull();
    }

    @Test
    void aBlockTypeThatWasCreatedSinceIsACubeInTheNextDrawing() {
        assertThat(shifted("new", 0, 0, 0)).isNull();
        WBlockType created = blockType(Shape.CUBE);
        when(blockTypeService.findByBlockId(any(), eq("new"))).thenReturn(Optional.of(created));

        drawing = shifter.newDrawing();

        assertThat(shifted("new", 0, 0, 0)).hasSize(24);
    }

    private List<Float> shifted(String blockTypeId, int x, int y, int z) {
        Block block = Block.builder()
                .position(Vector3Int.builder().x(x).y(y).z(z).build())
                .blockTypeId(blockTypeId)
                .build();
        drawing.shift("earth:town", block, Random::nextDouble);
        return block.getOffsets();
    }

    private static List<Float> corner(List<Float> offsets, int index) {
        return offsets.subList(index * 3, index * 3 + 3);
    }

    private static WBlockType blockType(Shape shape) {
        WBlockType blockType = mock(WBlockType.class);
        when(blockType.getPublicData())
                .thenReturn(BlockType.builder()
                        .modifiers(Map.of(
                                BlockUtil.DEFAULT_STATUS,
                                BlockModifier.builder()
                                        .visibility(VisibilityModifier.builder()
                                                .shape(shape.getTsIndex())
                                                .build())
                                        .build()))
                        .build());
        return blockType;
    }
}
