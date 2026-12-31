package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.PhysicsModifier;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.OpenableService.Kind;
import de.mhus.nimbus.world.shared.layer.OpenableService.Opening;
import de.mhus.nimbus.world.shared.layer.OpenableService.Options;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OpenableServiceTest {

    private static final String WORLD = "earth:town";

    /** Along x = 0, the hinge is at the lower corner. */
    private static final List<Float> OPEN_DOOR = List.of(
            0f, 0f, 0f, -0.8f, 0f, 0f, -0.8f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -0.8f, 0f, 0f, -0.8f, 0f, 0f, 0f, 0f, 0f);

    @Mock
    private WLayerService layerService;

    @Mock
    private EditDraftService draftService;

    @Mock
    private WBlockTypeService blockTypeService;

    @Mock
    private WWorldService worldService;

    @Captor
    private ArgumentCaptor<Collection<LayerBlock>> written;

    private final WLayer ground = WLayer.builder()
            .worldId(WORLD)
            .name("ground")
            .layerDataId("ground")
            .layerType(LayerType.GROUND)
            .enabled(true)
            .epoches(List.of(0))
            .build();
    private OpenableService service;

    @BeforeEach
    void setUp() {
        service = new OpenableService(
                new VisibleBlockService(layerService, draftService), blockTypeService, worldService);
        lenient().when(layerService.findByWorldId(WORLD, 0)).thenReturn(List.of(ground));
        lenient().when(draftService.findBlock(any(), anyInt(), any())).thenReturn(Optional.empty());
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        WWorld world = new WWorld();
        world.setPublicData(info);
        lenient().when(worldService.getByWorldId(anyString())).thenReturn(Optional.of(world));
        BlockModifier open = BlockModifier.builder()
                .visibility(VisibilityModifier.builder().offsets(OPEN_DOOR).build())
                .build();
        blockType("door", BlockTypeType.DOOR, Map.of("default", new BlockModifier(), "open", open));
        blockType("window", BlockTypeType.WINDOW, Map.of("default", new BlockModifier(), "open", open));
        blockType("stone", BlockTypeType.BLOCK, Map.of("default", new BlockModifier()));
    }

    @Test
    void opensBothHalvesOfADoor() {
        store(block("door", 4, 70, 5));
        store(block("door", 4, 71, 5));
        store(block("stone", 4, 72, 5));

        var result = set(options(null), at(4, 71, 5));

        assertThat(result)
                .extracting(OpenableService.Openable::position)
                .containsExactlyInAnyOrder(at(4, 70, 5), at(4, 71, 5));
        assertThat(result.getFirst().serverInfo()).isEqualTo(Map.of("action", "door", "value", "toggle"));
        assertThat(drafts().values()).hasSize(2).allSatisfy(block -> {
            assertThat(block.getMetadata().getInteractive()).isTrue();
            assertThat(block.getModifiers().get("default").getPhysics())
                    .returns(true, PhysicsModifier::getSolid)
                    .returns(false, PhysicsModifier::getAutoClimbable);
            assertThat(block.getModifiers().get("open").getPhysics().getSolid()).isFalse();
            assertThat(block.getModifiers().get("open").getVisibility()).isNull();
        });
    }

    @Test
    void putsTheHingeToTheOtherSide() {
        store(block("door", 4, 70, 5));

        set(options(Opening.MIRRORED), at(4, 70, 5));

        List<Float> offsets = drafts().get(vector(4, 70, 5))
                .getModifiers()
                .get("open")
                .getVisibility()
                .getOffsets();
        // Now along x = 1
        assertThat(IntStream.range(0, 8).mapToObj(corner -> offsets.get(corner * 3)))
                .containsExactly(0.8f, 0f, 0f, 0.8f, 0.8f, 0f, 0f, 0.8f);
    }

    @Test
    void turnsABlockWithItsOwnLook() {
        Block wall = block("stone", 4, 70, 5);
        wall.setRotation(RotationXY.builder().x(0).y(270).build());
        wall.setModifiers(Map.of(
                "0",
                BlockModifier.builder()
                        .visibility(VisibilityModifier.builder().shape(26).build())
                        .build()));
        store(wall);

        set(options(Opening.TURNED), at(4, 70, 5));

        Map<String, BlockModifier> modifiers = drafts().get(vector(4, 70, 5)).getModifiers();
        assertThat(modifiers).containsOnlyKeys("default", "open");
        assertThat(modifiers.get("default").getVisibility().getRotation()).isNull();
        assertThat(modifiers.get("open").getVisibility())
                .returns(26, VisibilityModifier::getShape)
                .returns(RotationXY.builder().x(0).y(0).build(), VisibilityModifier::getRotation);
    }

    @Test
    void groupsWindowsOfOneChunk() {
        store(block("window", 4, 70, 5));
        store(block("window", 5, 70, 5));
        store(block("window", 16, 70, 5));
        Options together = new Options(null, null, true, Map.of("condition", "state.a.b"));

        assertThat(service.set(WORLD, List.of(at(4, 70, 5), at(5, 70, 5)), together, null))
                .extracting(OpenableService.Openable::serverInfo)
                .containsOnly(Map.of(
                        "action", "window",
                        "value", "toggle",
                        "toggleType", "group",
                        "toggleGroup", "4,70,5",
                        "condition", "state.a.b"));
        assertThatThrownBy(() -> service.set(WORLD, List.of(at(5, 70, 5), at(16, 70, 5)), together, null))
                .hasMessageContaining("same chunk");
    }

    @Test
    void needsALookForOpen() {
        store(block("door", 4, 70, 5));
        store(block("stone", 8, 70, 5));

        assertThatThrownBy(() -> set(options(null), at(4, 70, 5), at(8, 70, 5)))
                .hasMessageContaining("stone at 8,70,5");
        assertThatThrownBy(() -> set(options(null), at(9, 70, 5))).hasMessageContaining("No block at 9,70,5");
        verify(draftService, never()).write(any(), anyInt(), any(), any());
        set(new Options(Opening.HIDDEN, Kind.WINDOW, false, null), at(8, 70, 5));
        assertThat(drafts().get(vector(8, 70, 5))
                        .getModifiers()
                        .get("open")
                        .getVisibility()
                        .getShape())
                .isZero();
    }

    private List<OpenableService.Openable> set(Options options, BlockPosition... positions) {
        return service.set(WORLD, List.of(positions), options, null);
    }

    private Map<Vector3Int, Block> drafts() {
        verify(draftService).write(eq(ground), eq(0), eq(null), written.capture());
        return written.getValue().stream()
                .map(LayerBlock::getBlock)
                .collect(Collectors.toMap(Block::getPosition, block -> block));
    }

    private void store(Block block) {
        Vector3Int position = block.getPosition();
        lenient()
                .when(layerService.findBlockOrigin(
                        eq(WORLD), eq(position.getX()), eq(position.getY()), eq(position.getZ()), any()))
                .thenReturn(new WLayerService.BlockOrigin(
                        ground,
                        new WLayerTerrain(),
                        null,
                        LayerBlock.builder().block(block).build()));
    }

    private void blockType(String name, BlockTypeType type, Map<String, BlockModifier> modifiers) {
        BlockType blockType =
                BlockType.builder().name(name).type(type).modifiers(modifiers).build();
        lenient()
                .when(blockTypeService.findByBlockId(any(), eq(name)))
                .thenReturn(Optional.of(
                        WBlockType.builder().name(name).publicData(blockType).build()));
    }

    private static Options options(Opening opening) {
        return new Options(opening, null, false, null);
    }

    private static Block block(String type, int x, int y, int z) {
        return Block.builder().blockTypeId(type).position(vector(x, y, z)).build();
    }

    private static BlockPosition at(int x, int y, int z) {
        return new BlockPosition(x, y, z);
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
