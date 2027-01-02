package de.mhus.nimbus.world.generator.blocks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.generator.blocks.ModelDrawService.Shape;
import de.mhus.nimbus.world.generator.blocks.painter.ChessboardBlockPainterProvider;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.ModelEditService;
import de.mhus.nimbus.world.shared.layer.WEditCacheService;
import de.mhus.nimbus.world.shared.session.WSessionService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class ModelDrawServiceTest {

    private static final String WORLD = "earth:town";
    private static final String LAYER = "structures";

    @Mock
    private WSessionService sessionService;

    @Mock
    private WEditCacheService cacheService;

    @Mock
    private WWorldService worldService;

    @Mock
    private ModelEditService modelService;

    @Captor
    private ArgumentCaptor<Map<Vector3Int, LayerBlock>> set;

    @Captor
    private ArgumentCaptor<Set<Vector3Int>> removed;

    private BlockManipulatorService manipulatorService;
    private ModelDrawService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        manipulatorService = new BlockManipulatorService(
                List.of(
                        new CubeBlockManipulator(),
                        new CubeOutlineBlockManipulator(),
                        new StairsBlockManipulator(),
                        new RemoveSelectionBlockManipulator(sessionService)),
                List.of(new ChessboardBlockPainterProvider()),
                objectMapper,
                sessionService,
                cacheService,
                worldService);
        service = new ModelDrawService(manipulatorService, modelService, objectMapper);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(new WWorld()));
    }

    @Test
    void drawsAHutWithADoorAsOneChange() {
        draw(
                true,
                cube("cube-outline", "n:s", 0, 0, 0, 5, 4, 5).build(),
                cube("cube", null, 2, 1, 0, 1, 2, 1).cut(true).build());

        assertThat(set.getValue()).hasSize(5 * 4 * 5 - 3 * 2 * 3 - 2).doesNotContainKey(at(2, 1, 0));
        assertThat(removed.getValue()).isEmpty();
        verifyNoInteractions(cacheService);
    }

    @Test
    void aLaterShapeCoversTheEarlierOnes() {
        when(modelService.findPositions(WORLD, LAYER, "hut", 0)).thenReturn(Set.of(at(0, 0, 0), at(1, 0, 0)));

        draw(
                false,
                cube("cube", null, 0, 0, 0, 2, 1, 1).cut(true).build(),
                cube("cube", "n:d", 1, 0, 0, 1, 1, 1).yaw(90.0).build());

        assertThat(removed.getValue()).containsExactly(at(0, 0, 0));
        var block = set.getValue().get(at(1, 0, 0)).getBlock();
        assertThat(block.getBlockTypeId()).isEqualTo("n:d");
        assertThat(block.getRotation().getY()).isEqualTo(90);
    }

    @Test
    void usesPaintersAndKeepsExistingBlocks() {
        when(modelService.findPositions(WORLD, LAYER, "hut", 0)).thenReturn(Set.of(at(0, 0, 0)));

        draw(
                false,
                Shape.builder()
                        .shape("cube")
                        .block("n:s")
                        .painter("chessboard")
                        .parameters(Map.of(
                                "position",
                                Map.of("x", 0, "y", 0, "z", 0),
                                "width",
                                3,
                                "height",
                                1,
                                "depth",
                                1,
                                "blockType0",
                                "n:s",
                                "blockType1",
                                "n:d",
                                "painterFlavor",
                                "no-overwrite"))
                        .build());

        assertThat(set.getValue()).containsOnlyKeys(at(1, 0, 0), at(2, 0, 0));
        assertThat(set.getValue().get(at(1, 0, 0)).getBlock().getBlockTypeId()).isEqualTo("n:d");
    }

    @Test
    void stairsToTheNorthClimbToPositiveZ() {
        draw(
                true,
                Shape.builder()
                        .shape("stairs")
                        .block("n:s")
                        .parameters(
                                Map.of("position", Map.of("x", 0, "y", 0, "z", 0), "steps", 2, "direction", "north"))
                        .build());

        assertThat(set.getValue()).containsKeys(at(0, 0, 0), at(0, 1, 1));
    }

    @Test
    void refusesWhatItCannotDraw() {
        assertThat(service.catalog().shapes())
                .extracting(ModelDrawService.ShapeInfo::name)
                .containsExactly("cube", "cube-outline", "stairs");
        assertFails(cube("remove-selection", "n:s", 0, 0, 0, 1, 1, 1), "Unknown shape");
        assertFails(cube("cube", "n:s", 0, 0, 0, 1, 1, 1).painter("typo"), "Unknown painter");
        assertFails(cube("cube", "n:s", 0, 0, 0, 0, 1, 1), "width");
        assertFails(cube("cube", null, 0, 0, 0, 1, 1, 1), "block is required");
        assertFails(cube("cube", "n:s", 0, 0, 0, 1000, 1000, 1000), "More than");
    }

    @Test
    void cutsInTheAirHaveALimitToo() {
        assertFails(cube("cube", null, 0, 0, 0, 1000, 255, 1000).cut(true), "More than 1000000 positions");
        assertFails(cube("cube", null, 0, 0, 0, 100_000, 1, 1).cut(true), "width can be 1000 at most");
    }

    private void assertFails(Shape.ShapeBuilder shape, String message) {
        assertThatThrownBy(() -> service.draw(WORLD, LAYER, "hut", true, List.of(shape.build()), 0))
                .hasMessageContaining(message);
    }

    private void draw(boolean create, Shape... shapes) {
        service.draw(WORLD, LAYER, "hut", create, List.of(shapes), 0);
        verify(modelService)
                .editBlocks(eq(WORLD), eq(LAYER), eq("hut"), anyBoolean(), set.capture(), removed.capture(), any());
    }

    private static Shape.ShapeBuilder cube(
            String shape, String block, int x, int y, int z, int width, int height, int depth) {
        return Shape.builder()
                .shape(shape)
                .block(block)
                .parameters(Map.of(
                        "position", Map.of("x", x, "y", y, "z", z), "width", width, "height", height, "depth", depth));
    }

    private static Vector3Int at(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
