package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.layer.GroundEditService.PathPoint;
import de.mhus.nimbus.world.shared.layer.GroundEditService.PathRequest;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundLevel;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntBinaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** One chunk of 32 x 32 columns, of which only the highest block is stored. */
@ExtendWith(MockitoExtension.class)
class GroundEditServiceTest {

    private static final String WORLD = "earth:town";
    private static final int SIZE = 32;

    @Mock
    private WLayerService layerService;

    @Mock
    private EditDraftService draftService;

    @Mock
    private GroundSurveyService surveyService;

    @Mock
    private WBlockTypeService blockTypeService;

    @Mock
    private WWorldService worldService;

    @Mock
    private WLayerTerrainChangeService changeService;

    @Mock
    private LayerWriteLock writeLock;

    @Captor
    private ArgumentCaptor<Collection<LayerBlock>> drafted;

    private GroundEditService service;

    @BeforeEach
    void setUp() {
        service = new GroundEditService(
                layerService,
                draftService,
                surveyService,
                blockTypeService,
                worldService,
                changeService,
                new TerrainCommitService(layerService, changeService, draftService, writeLock),
                writeLock);
        WWorld world = new WWorld();
        WorldInfo info = new WorldInfo();
        info.setChunkSize(SIZE);
        world.setPublicData(info);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        lenient()
                .when(layerService.findByWorldId(WORLD))
                .thenReturn(List.of(
                        layer("flora", LayerType.GROUND, 10, false),
                        layer("ground", LayerType.GROUND, 100, true),
                        layer("structures", LayerType.MODEL, 20, false)));
        lenient().when(layerService.loadTerrainChunk(any(), any(), any())).thenReturn(Optional.empty());
        lenient().when(surveyService.groundLevels(any(), anyInt(), any())).thenReturn(Map.of());
        lenient().when(blockTypeService.findByBlockId(any(), anyString())).thenReturn(Optional.of(new WBlockType()));
        lenient().when(blockTypeService.findByBlockId(any(), eq("typo"))).thenReturn(Optional.empty());
        ground((x, z) -> 60);
    }

    @Test
    void replacesTheGroundAndAddsABorderThatIsOpenAtTheEnds() {
        var result =
                service.drawPath(WORLD, path(2, 10, 8, 10).width(1).edge("curb").build());

        assertThat(result.layer()).isEqualTo("ground");
        assertThat(result.steps()).isEqualTo(7);
        assertThat(result.maxCut()).isZero();
        assertThat(result.maxFill()).isZero();
        assertThat(result.corners()).containsExactly(new BlockPosition(2, 60, 10), new BlockPosition(8, 60, 10));
        Map<Vector3Int, String> blocks = drafted();
        assertThat(blocks).hasSize(21).containsEntry(vector(2, 60, 10), "road");
        assertThat(blocks).containsEntry(vector(2, 60, 9), "curb").containsEntry(vector(8, 60, 11), "curb");
        assertThat(blocks).doesNotContainKeys(vector(1, 60, 10), vector(9, 60, 10));
    }

    @Test
    void cutsThroughAMoundAndClosesTheHoles() {
        ground((x, z) -> x == 5 ? 62 : 60);

        var result = service.drawPath(WORLD, path(2, 10, 8, 10).width(1).build());

        assertThat(result.maxCut()).isEqualTo(2);
        Map<Vector3Int, String> blocks = drafted();
        assertThat(blocks).containsEntry(vector(5, 60, 10), "road").containsEntry(vector(5, 62, 10), "n:0");
        assertThat(blocks).containsEntry(vector(5, 61, 9), "grass").containsEntry(vector(5, 61, 11), "grass");
        assertThat(blocks).doesNotContainKey(vector(5, 61, 10));
    }

    @Test
    void closesTheSidesOfADeepHole() {
        var result = service.editBlocks(
                WORLD, null, null, List.of(), List.of(new BlockPosition(5, 60, 5), new BlockPosition(5, 70, 5)));

        assertThat(result.removed()).isEqualTo(1);
        assertThat(result.noBlock()).isEqualTo(1);
        assertThat(drafted()).isEqualTo(Map.of(vector(5, 60, 5), "n:0", vector(5, 59, 5), "grass"));

        ground((x, z) -> x < 5 ? 63 : 60);
        service.editBlocks(WORLD, null, null, List.of(), List.of(new BlockPosition(4, 63, 5)));
        verify(draftService, org.mockito.Mockito.times(2)).write(any(), eq(0), isNull(), drafted.capture());
        assertThat(byPosition(drafted.getValue()))
                .isEqualTo(Map.of(vector(4, 63, 5), "n:0", vector(4, 62, 5), "grass"));
    }

    @Test
    void replacedBlockKeepsItsServerInfo() {
        LayerBlock portal = block(5, 61, 5, "old");
        portal.getBlock()
                .setMetadata(BlockMetadata.builder()
                        .server(Map.of("action", "teleport"))
                        .client(Map.of("confirm", "Go"))
                        .build());
        chunk("ground", List.of(portal, block(6, 61, 5, "grass")));

        var result =
                service.editBlocks(WORLD, null, null, List.of(placement(5, false), placement(6, false)), List.of());

        assertThat(result.infoKept()).isEqualTo(1);
        verify(draftService).write(any(), eq(0), isNull(), drafted.capture());
        LayerBlock changed = drafted.getValue().stream()
                .filter(block -> block.getBlock().getPosition().equals(vector(5, 61, 5)))
                .findFirst()
                .orElseThrow();
        assertThat(changed.getBlock().getBlockTypeId()).isEqualTo("new");
        assertThat(changed.getBlock().getMetadata()).isEqualTo(portal.getBlock().getMetadata());

        assertThat(service.editBlocks(WORLD, null, null, List.of(placement(5, true)), List.of())
                        .infoKept())
                .isZero();
    }

    private static ModelEditService.BlockPlacement placement(int x, boolean dropInfo) {
        return new ModelEditService.BlockPlacement(
                new BlockPosition(x, 61, 5), "new", null, null, null, null, dropInfo);
    }

    @Test
    void leadsAroundBuildingsAndLeavesPlantsStanding() {
        List<LayerBlock> wall = new ArrayList<>();
        for (int z = 5; z <= 14; z++) {
            wall.add(block(5, 61, z, "wall"));
        }
        chunk("structures", wall);

        service.drawPath(WORLD, path(2, 10, 8, 10).width(1).build());

        Map<Vector3Int, String> blocks = drafted();
        assertThat(blocks.keySet()).noneMatch(position -> position.getX() == 5 && position.getZ() <= 14);
        assertThat(blocks).containsEntry(vector(5, 60, 15), "road");
    }

    @Test
    void crossesWhatADraftOfItsLayerRemoves() {
        List<LayerBlock> plants = new ArrayList<>();
        Map<String, List<LayerBlock>> removed = Map.of("", new ArrayList<>());
        for (int z = 0; z < SIZE; z++) {
            plants.add(block(5, 61, z, "bush"));
            removed.get("").add(ModelEditService.air(vector(5, 61, z)));
        }
        chunk("structures", plants);
        // The draft of another layer does not remove them
        lenient()
                .when(draftService.findBlocksByModel(
                        argThat(layer -> layer != null && "flora".equals(layer.getName())), anyInt()))
                .thenReturn(removed);
        assertThatThrownBy(() ->
                        service.drawPath(WORLD, path(2, 10, 8, 10).width(1).build()))
                .isInstanceOf(IllegalArgumentException.class);

        lenient()
                .when(draftService.findBlocksByModel(
                        argThat(layer -> layer != null && "structures".equals(layer.getName())), anyInt()))
                .thenReturn(removed);
        service.drawPath(WORLD, path(2, 10, 8, 10).width(1).build());

        assertThat(drafted()).containsEntry(vector(5, 60, 10), "road");
    }

    @Test
    void climbsToAGivenHeightAndFillsBelow() {
        var result = service.drawPath(
                WORLD,
                PathRequest.builder()
                        .points(List.of(new PathPoint(2, null, 10), new PathPoint(8, 63, 10)))
                        .width(1)
                        .block("road")
                        .build());

        assertThat(result.maxFill()).isEqualTo(3);
        assertThat(drafted())
                .containsEntry(vector(8, 63, 10), "road")
                .containsEntry(vector(8, 62, 10), "grass")
                .containsEntry(vector(8, 61, 10), "grass");
    }

    @Test
    void turnsAStepIntoASlopeWithoutGaps() {
        ground((x, z) -> x < 5 ? 60 : 61);

        service.drawPath(WORLD, path(2, 10, 8, 10).width(1).build());

        Map<Vector3Int, LayerBlock> blocks = draftedBlocks();
        // Top corners: y of (-x -z), (+x -z), (+x +z), (-x +z)
        assertThat(topOffsets(blocks.get(vector(4, 60, 10)))).containsExactly(0f, 0.5f, 0.5f, 0f);
        assertThat(topOffsets(blocks.get(vector(5, 61, 10)))).containsExactly(-0.5f, 0f, 0f, -0.5f);
        // The ground next to the path follows at the shared corner only
        assertThat(blocks.get(vector(4, 60, 9)).getBlock().getBlockTypeId()).isEqualTo("grass");
        assertThat(topOffsets(blocks.get(vector(4, 60, 9)))).containsExactly(0f, 0f, 0.5f, 0f);
        assertThat(topOffsets(blocks.get(vector(5, 61, 11)))).containsExactly(-0.5f, 0f, 0f, 0f);
        assertThat(blocks.get(vector(3, 60, 10)).getBlock().getOffsets()).isNull();
    }

    @Test
    void straightensASurfaceThatIsCovered() {
        List<LayerBlock> uneven = new ArrayList<>();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                LayerBlock block = block(x, 60, z, "grass");
                block.getBlock().setOffsets(Collections.nCopies(24, -0.2f));
                uneven.add(block);
            }
        }
        chunk("ground", uneven);

        service.drawPath(
                WORLD,
                PathRequest.builder()
                        .points(List.of(new PathPoint(2, null, 10), new PathPoint(8, 63, 10)))
                        .width(1)
                        .block("road")
                        .build());

        LayerBlock covered = draftedBlocks().get(vector(8, 60, 10));
        assertThat(covered.getBlock().getBlockTypeId()).isEqualTo("grass");
        assertThat(covered.getBlock().getOffsets()).isNull();
    }

    @Test
    void staysLevelBelowBuildings() {
        ground((x, z) -> x < 5 ? 60 : 61);
        chunk("structures", List.of(block(5, 62, 11, "wall")));

        service.drawPath(WORLD, path(2, 10, 8, 10).width(1).build());

        assertThat(topOffsets(draftedBlocks().get(vector(4, 60, 10)))).containsExactly(0f, 0.5f, 0f, 0f);
    }

    @Test
    void neverMovesACornerBelowAHigherNeighbour() {
        assertThat(GroundSmoothing.offset(61, List.of(60, 60, 61, 62))).isZero();
        assertThat(GroundSmoothing.offset(61, List.of(58, 58, 61, 62))).isZero();
        assertThat(GroundSmoothing.offset(62, List.of(58, 58, 61, 62))).isEqualTo(-0.5);
        assertThat(GroundSmoothing.offset(60, List.of(60, 61, 61, 61))).isEqualTo(0.5);
    }

    @Test
    void avoidsWaterAndRefusesWhatIsNotPossible() {
        Map<GroundColumn, GroundLevel> river = new HashMap<>();
        for (int z = 0; z < SIZE; z++) {
            river.put(new GroundColumn(5, z), new GroundLevel(60, true));
        }
        lenient().when(surveyService.groundLevels(any(), anyInt(), any())).thenReturn(river);

        assertThatThrownBy(() -> service.drawPath(WORLD, path(2, 10, 8, 10).build()))
                .hasMessageContaining("no route");
        assertThatThrownBy(() -> service.drawPath(WORLD, path(2, 10, 5, 10).build()))
                .hasMessageContaining("water");
        assertThatThrownBy(() ->
                        service.drawPath(WORLD, path(2, 10, 4, 10).edge("typo").build()))
                .hasMessageContaining("typo");
        assertThatThrownBy(() -> service.drawPath(
                        WORLD, path(2, 10, 4, 10).layer("structures").build()))
                .hasMessageContaining("flora, ground");
        verify(draftService, never()).write(any(), anyInt(), any(), any());
    }

    @Test
    void previewDraftsNothing() {
        assertThat(service.drawPath(WORLD, path(2, 10, 8, 10).preview(true).build())
                        .drafted())
                .isPositive();
        verify(draftService, never()).write(any(), anyInt(), any(), any());
    }

    private static PathRequest.PathRequestBuilder path(int fromX, int fromZ, int toX, int toZ) {
        return PathRequest.builder()
                .points(List.of(new PathPoint(fromX, null, fromZ), new PathPoint(toX, null, toZ)))
                .width(2)
                .block("road");
    }

    private void ground(IntBinaryOperator height) {
        List<LayerBlock> blocks = new ArrayList<>();
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                blocks.add(block(x, height.applyAsInt(x, z), z, "grass"));
            }
        }
        chunk("ground", blocks);
    }

    private void chunk(String layer, List<LayerBlock> blocks) {
        lenient()
                .when(layerService.loadTerrainChunk(WORLD, layer + "-data", "0:0"))
                .thenReturn(Optional.of(LayerChunkData.builder().blocks(blocks).build()));
    }

    private Map<Vector3Int, String> drafted() {
        verify(draftService).write(any(), eq(0), isNull(), drafted.capture());
        return byPosition(drafted.getValue());
    }

    private Map<Vector3Int, LayerBlock> draftedBlocks() {
        verify(draftService).write(any(), eq(0), isNull(), drafted.capture());
        Map<Vector3Int, LayerBlock> blocks = new HashMap<>();
        drafted.getValue().forEach(block -> blocks.put(block.getBlock().getPosition(), block));
        return blocks;
    }

    private static List<Float> topOffsets(LayerBlock block) {
        List<Float> offsets = block.getBlock().getOffsets();
        return List.of(offsets.get(13), offsets.get(16), offsets.get(19), offsets.get(22));
    }

    private static Map<Vector3Int, String> byPosition(Collection<LayerBlock> blocks) {
        Map<Vector3Int, String> types = new HashMap<>();
        blocks.forEach(block ->
                types.put(block.getBlock().getPosition(), block.getBlock().getBlockTypeId()));
        return types;
    }

    private static WLayer layer(String name, LayerType type, int order, boolean baseGround) {
        return WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerDataId(name + "-data")
                .layerType(type)
                .order(order)
                .baseGround(baseGround)
                .epoches(List.of(0))
                .build();
    }

    private static LayerBlock block(int x, int y, int z, String type) {
        return GroundEditService.block(vector(x, y, z), type, null);
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
