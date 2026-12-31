package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FaceVisibilityServiceTest {

    private static final int ALL = 63;

    @Mock
    private WBlockTypeService blockTypeService;

    private FaceVisibilityService service;

    @BeforeEach
    void setUp() {
        service = new FaceVisibilityService(blockTypeService);
        type("n:ground", BlockTypeType.GROUND);
        type("n:stairs", BlockTypeType.STAIRS);
        type("n:w", BlockTypeType.WATER);
    }

    @Test
    void hidesFacesBetweenGroundBlocks() {
        Block west = block("n:ground", 5, 10, 5);
        Block east = block("n:ground", 6, 10, 5);
        Block south = block("n:ground", 5, 10, 6);
        Block above = block("n:ground", 5, 11, 5);

        apply(west, east, south, above);

        assertThat(west.getFaceVisibility()).isEqualTo(ALL - 8 - 16 - 1);
        assertThat(east.getFaceVisibility()).isEqualTo(ALL - 4);
        assertThat(south.getFaceVisibility()).isEqualTo(ALL - 32);
        assertThat(above.getFaceVisibility()).isEqualTo(ALL - 2);
    }

    @Test
    void showsFacesAgainWhenTheNeighborIsGone() {
        Block block = block("n:ground", 5, 10, 5);
        block.setFaceVisibility(ALL - 32);

        apply(block);

        assertThat(block.getFaceVisibility()).isEqualTo(ALL);
    }

    @Test
    void besideALowerPathTheSideStaysVisible() {
        VisibilityModifier visibility = new VisibilityModifier();
        visibility.setOffsets(raise(-0.0625f, -0.0625f, -0.0625f, -0.0625f));
        BlockModifier modifier = new BlockModifier();
        modifier.setVisibility(visibility);
        type("n:path", BlockTypeType.PATH).setModifiers(Map.of("default", modifier));
        Block ground = block("n:ground", 5, 10, 5);
        Block path = block("n:path", 6, 10, 5);
        Block nextPath = block("n:path", 7, 10, 5);
        Block below = block("n:ground", 6, 9, 5);

        apply(ground, path, nextPath, below);

        assertThat(ground.getFaceVisibility()).isEqualTo(ALL);
        assertThat(path.getFaceVisibility()).isEqualTo(ALL - 4 - 8 - 2);
        assertThat(below.getFaceVisibility()).isEqualTo(ALL - 1);
    }

    @Test
    void otherTypesNeitherHideNorChange() {
        Block ground = block("n:ground", 5, 10, 5);
        Block stairs = block("n:stairs", 6, 10, 5);

        apply(ground, stairs);

        assertThat(ground.getFaceVisibility()).isEqualTo(ALL);
        assertThat(stairs.getFaceVisibility()).isNull();
    }

    @Test
    void blockTypesWithoutTypeAreLeftAlone() {
        type("w:154", null);
        Block ground = block("n:ground", 5, 10, 5);
        Block untyped = block("w:154", 6, 10, 5);
        Block unknown = block("w:unknown", 5, 10, 6);

        apply(ground, untyped, unknown);

        assertThat(ground.getFaceVisibility()).isEqualTo(ALL);
        assertThat(untyped.getFaceVisibility()).isNull();
        assertThat(unknown.getFaceVisibility()).isNull();
    }

    @Test
    void waterShowsItsSidesOnlyBesideAir() {
        Block upper = block("n:w", 5, 11, 5);
        Block bed = block("n:ground", 5, 10, 5);
        Block lower = block("n:w", 6, 10, 5);
        Block bank = block("n:ground", 5, 11, 6);
        Block neighbor = block("n:w", 5, 11, 4);

        apply(upper, bed, lower, bank, neighbor, block("n:ground", 4, 11, 5));

        // Open to the top and over the lower water
        assertThat(upper.getFaceVisibility()).isEqualTo(1 + 8);
        // The ground is visible through the water
        assertThat(bed.getFaceVisibility()).isEqualTo(ALL);
    }

    @Test
    void waterHidesItsSideAboveASlope() {
        Block upper = block("n:w", 5, 11, 5);
        upper.setOffsets(raise(0, -0.5f, -0.5f, 0));
        Block lower = block("n:w", 6, 10, 5);
        lower.setOffsets(raise(0.5f, 0, 0, 0.5f));
        Block lowest = block("n:w", 5, 10, 6);

        apply(upper, lower, lowest);

        // The slope meets the lower water in the east, but not the flat water in the front
        assertThat(upper.getFaceVisibility() & (8 + 16)).isEqualTo(16);
    }

    @Test
    void waterHidesItsSidesAtTheBoundary() {
        Block water = block("n:w", 0, 10, 31);

        apply(water);

        assertThat(water.getFaceVisibility()).isEqualTo(1 + 2 + 8 + 32);
    }

    @Test
    void keepsFixedFaces() {
        Block fixed = block("n:ground", 5, 10, 5);
        fixed.setFaceVisibility(64 | 1);

        apply(fixed, block("n:ground", 5, 11, 5));

        assertThat(fixed.getFaceVisibility()).isEqualTo(65);
    }

    @Test
    void boundaryFacesStayVisible() {
        Block block = block("n:ground", -32, 10, -1);

        apply(-1, -1, block, block("n:ground", -33, 10, -1), block("n:ground", -32, 10, 0));

        assertThat(block.getFaceVisibility()).isEqualTo(ALL);
    }

    private void apply(Block... blocks) {
        apply(0, 0, blocks);
    }

    private void apply(int cx, int cz, Block... blocks) {
        service.apply(List.of(blocks), cx, cz, 32, "test:world");
    }

    private BlockType type(String id, BlockTypeType type) {
        BlockType data = new BlockType();
        data.setType(type);
        WBlockType entity = new WBlockType();
        entity.setPublicData(data);
        lenient().when(blockTypeService.findByBlockId(any(), eq(id))).thenReturn(Optional.of(entity));
        return data;
    }

    private static List<Float> raise(float... corners) {
        List<Float> offsets = new ArrayList<>(Collections.nCopies(24, 0f));
        for (int corner = 0; corner < corners.length; corner++) {
            offsets.set((4 + corner) * 3 + 1, corners[corner]);
        }
        return offsets;
    }

    private static Block block(String type, int x, int y, int z) {
        Block block = new Block();
        block.setBlockTypeId(type);
        block.setPosition(Vector3Int.builder().x(x).y(y).z(z).build());
        return block;
    }
}
