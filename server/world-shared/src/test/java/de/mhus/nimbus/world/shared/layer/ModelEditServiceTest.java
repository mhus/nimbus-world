package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPlacement;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import de.mhus.nimbus.world.shared.layer.ModelEditService.PlaceRequest;
import de.mhus.nimbus.world.shared.layer.ModelEditService.PrefabFilter;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundLevel;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ModelEditServiceTest {

    private static final String WORLD = "earth:town";
    private static final String REGION = "@region:earth";
    private static final String LAYER = "structures";

    @Mock
    private WLayerService layerService;

    @Mock
    private WLayerModelRepository modelRepository;

    @Mock
    private WBlockTypeService blockTypeService;

    @Mock
    private GroundSurveyService surveyService;

    @Mock
    private WLayerModelChangeService changeService;

    @Mock
    private EditDraftService draftService;

    @Mock
    private WorldRedisLockService lockService;

    @Captor
    private ArgumentCaptor<Collection<LayerBlock>> drafted;

    private ModelEditService service;

    /** Placed at 10,5,20 and turned once: local (1,0,0) is world (10,5,21). */
    private final WLayerModel mill = WLayerModel.builder()
            .id("id-mill")
            .name("mill")
            .worldId(WORLD)
            .layerDataId("town-data")
            .mountX(10)
            .mountY(5)
            .mountZ(20)
            .rotation(1)
            .order(100)
            .referenceModelId(REGION + "/mill")
            .build();

    private final WLayerModel prefab = WLayerModel.builder()
            .id("id-prefab")
            .name("mill")
            .title("Old Mill")
            .worldId(REGION)
            .layerDataId("region-data")
            .sizeX(8)
            .sizeY(20)
            .sizeZ(12)
            .parameters(Map.of("kind", "windmill", "style", "medieval"))
            .content(List.of(block(0, 0, 0, "wall"), block(1, 0, 0, "door")))
            .build();

    @BeforeEach
    void setUp() {
        service = new ModelEditService(
                layerService,
                new LayerModelResolver(modelRepository),
                blockTypeService,
                changeService,
                new ModelSitePlanner(surveyService, layerService),
                draftService,
                new LayerWriteLock(lockService));
        lenient().when(lockService.acquireGenericLock(any(), any())).thenReturn("token");

        WLayer town = layer(WORLD, "town-data");
        lenient().when(layerService.findByWorldIdAndName(WORLD, LAYER)).thenReturn(Optional.of(town));
        lenient().when(layerService.findByWorldId(WORLD)).thenReturn(List.of(town));
        lenient().when(layerService.findByWorldId(REGION)).thenReturn(List.of(layer(REGION, "region-data")));
        lenient().when(layerService.listModelSummaries("town-data")).thenReturn(List.of(mill));
        lenient().when(layerService.listModelSummaries("region-data")).thenReturn(List.of(prefab));
        lenient()
                .when(layerService.findModelSummaryByLayerDataIdAndName("town-data", "mill"))
                .thenReturn(Optional.of(mill));
        lenient().when(layerService.loadModelById("id-mill")).thenReturn(Optional.of(mill));
        lenient().when(layerService.updateModel(eq("id-mill"), any())).thenAnswer(call -> {
            call.<Consumer<WLayerModel>>getArgument(1).accept(mill);
            return Optional.of(mill);
        });
        lenient().when(layerService.saveModel(any(WLayerModel.class))).thenAnswer(call -> call.getArgument(0));
        lenient().when(layerService.transferModelToTerrain(any(), eq(true))).thenReturn(1);
        lenient().when(modelRepository.findByWorldIdAndName(REGION, "mill")).thenReturn(List.of(prefab));
        lenient().when(blockTypeService.findByBlockId(any(), anyString())).thenReturn(Optional.empty());
        lenient().when(blockTypeService.findByBlockId(any(), eq("n:stairs"))).thenReturn(Optional.of(new WBlockType()));
    }

    @Test
    void movesAModelWhileNobodyElseWritesTheLayer() {
        service.move(WORLD, LAYER, "mill", 12, null, null, null);

        var order = inOrder(lockService, layerService);
        order.verify(lockService).acquireGenericLock(eq("layer-write:" + WORLD + ":town-data"), any());
        order.verify(layerService).loadModelById("id-mill");
        order.verify(layerService).transferModelToTerrain("id-mill", true);
        order.verify(lockService).releaseGenericLock(any(), eq("token"));
    }

    @Test
    void placesAPrefabUnderAFreeNameAboveTheOthers() {
        var result = service.place(
                WORLD,
                LAYER,
                PlaceRequest.builder().prefab("mill").x(1).y(2).z(3).build());

        var state = result.model();
        assertThat(result.preview()).isFalse();
        assertThat(state.name()).isEqualTo("mill-2");
        assertThat(state.prefab()).isEqualTo(REGION + "/mill");
        assertThat(state.bounds()).isEqualTo(new Bounds(1, 2, 3, 2, 2, 3));
        assertThat(state.changedChunks()).isZero();
        assertThat(state.pendingBlocks()).isEqualTo(2);
        verify(draftService).write(any(), eq(0), eq("mill-2"), any());
        verify(layerService, never()).saveModel(any(WLayerModel.class));
    }

    @Test
    void standsOnTheHighestGroundWithAFoundationBelow() {
        ground(Map.of(new GroundColumn(0, 0), level(60), new GroundColumn(0, 1), level(58)));

        var result = service.place(
                WORLD, LAYER, onGround().rotation(1).foundation("n:stairs").build());

        assertThat(result.model().y()).isEqualTo(61);
        assertThat(result.model().bounds()).isEqualTo(new Bounds(0, 59, 0, 0, 61, 1));
        assertThat(result.site()).isEqualTo(new ModelEditService.Site(58, 60, 2, 0, 0, 0, 0));
        assertThat(drafted("mill-2"))
                .extracting(block -> block.getBlock().getPosition())
                .containsExactlyInAnyOrder(vector(0, 61, 0), vector(0, 61, 1), vector(0, 59, 1), vector(0, 60, 1));
    }

    @Test
    void previewReportsProblemsAndChangesNothing() {
        ground(Map.of(new GroundColumn(0, 0), new GroundLevel(60, true)));
        WLayer above = layer(WORLD, "ground-data");
        above.setName("ground");
        above.setOrder(500);
        above.setEpoches(List.of(0));
        WLayer town = layerService.findByWorldIdAndName(WORLD, LAYER).orElseThrow();
        when(layerService.findByWorldId(WORLD)).thenReturn(List.of(town, above));
        when(layerService.findTerrainPositions(eq(above), any())).thenReturn(Set.of(vector(1, 61, 0)));
        when(layerService.findTerrainPositions(eq(town), any())).thenReturn(Set.of(vector(0, 61, 0)));

        var result = service.place(WORLD, LAYER, onGround().preview(true).build());

        assertThat(result.preview()).isTrue();
        assertThat(result.model().hiddenBlocks()).isEqualTo(Map.of("ground", 1));
        assertThat(result.site()).isEqualTo(new ModelEditService.Site(60, 60, 0, 0, 1, 1, 1));
        verify(layerService, never()).saveModel(any(WLayerModel.class));
        verify(layerService, never()).transferModelToTerrain(any(), anyBoolean());
        verifyNoInteractions(changeService);
        verify(draftService, never()).write(any(), anyInt(), any(), any());
    }

    @Test
    void refusesPlacesWithoutGroundAndDeepFoundations() {
        ground(Map.of());
        assertThatThrownBy(() -> service.place(WORLD, LAYER, onGround().build()))
                .hasMessageContaining("no ground");

        ground(Map.of(new GroundColumn(0, 0), level(60), new GroundColumn(1, 0), level(10)));
        assertThatThrownBy(() -> service.place(
                        WORLD, LAYER, onGround().foundation("n:stairs").build()))
                .hasMessageContaining("deeper");
        assertThat(service.place(WORLD, LAYER, onGround().build()).site().openBlocks())
                .isEqualTo(50);
    }

    @Test
    void refusesUnknownPrefabsAndCollections() {
        assertThatThrownBy(() -> service.place(
                        WORLD,
                        LAYER,
                        PlaceRequest.builder().prefab("castle").x(0).y(0).z(0).build()))
                .hasMessageContaining(REGION + "/castle");
        assertThatThrownBy(() -> service.place(
                        WORLD,
                        LAYER,
                        PlaceRequest.builder()
                                .prefab("mill")
                                .x(0)
                                .y(0)
                                .z(0)
                                .epoch(3)
                                .build()))
                .hasMessageContaining("epoch 3");
        assertThatThrownBy(() -> service.remove(REGION, LAYER, "mill")).hasMessageContaining("collection");
        verify(layerService, never()).saveModel(any(WLayerModel.class));
    }

    @Test
    void hidesAModelOnTheMapAndShowsItAgain() {
        when(layerService.updateModel(eq("id-mill"), any())).thenAnswer(call -> {
            Consumer<WLayerModel> change = call.getArgument(1);
            change.accept(mill);
            return Optional.of(mill);
        });

        assertThat(service.setHiddenOnMap(WORLD, LAYER, "mill", true).hiddenOnMap())
                .isTrue();
        assertThat(service.setHiddenOnMap(WORLD, LAYER, "mill", false).hiddenOnMap())
                .isNull();
        assertThat(mill.getParameters()).isEmpty();
    }

    @Test
    void movesOnlyTheGivenValues() {
        var state = service.move(WORLD, LAYER, "mill", null, 7, null, 0);

        assertThat(state.x()).isEqualTo(10);
        assertThat(state.bounds()).isEqualTo(new Bounds(10, 7, 20, 11, 7, 20));
        assertThatThrownBy(() -> service.move(WORLD, LAYER, "mill", null, null, null, 90))
                .hasMessageContaining("rotation");
    }

    @Test
    void editsBlocksOfARotatedPrefabInWorldCoordinates() {
        var result = service.editBlocks(
                WORLD,
                LAYER,
                "mill",
                false,
                List.of(new BlockPlacement(new BlockPosition(10, 6, 21), "n:stairs", null, 90.0, null)),
                List.of(new BlockPosition(10, 5, 21), new BlockPosition(99, 5, 21)),
                null);

        assertThat(result.set()).isEqualTo(1);
        assertThat(result.removed()).isEqualTo(1);
        assertThat(result.notInModel()).isEqualTo(1);
        assertThat(result.model().bounds()).isEqualTo(new Bounds(10, 5, 20, 10, 6, 21));
        assertThat(result.model().pendingBlocks()).isEqualTo(2);
        List<LayerBlock> blocks = List.copyOf(drafted("mill"));
        Block stairs = blocks.get(0).getBlock();
        assertThat(stairs.getPosition()).isEqualTo(vector(10, 6, 21));
        assertThat(stairs.getRotation().getY()).isEqualTo(90);
        Block air = blocks.get(1).getBlock();
        assertThat(air.getPosition()).isEqualTo(vector(10, 5, 21));
        assertThat(air.getBlockTypeId()).isEqualTo("n:0");
        assertThat(mill.getContent()).isEmpty();
        assertThat(prefab.getContent()).hasSize(2);
    }

    @Test
    void editsADraftThatIsNotCommittedYet() {
        draft("hut", block(1, 1, 1, "wall"), block(2, 1, 1, "wall"));

        var result = service.editBlocks(
                WORLD,
                LAYER,
                "hut",
                false,
                List.of(),
                List.of(new BlockPosition(2, 1, 1), new BlockPosition(3, 1, 1)),
                0);

        assertThat(result.removed()).isEqualTo(1);
        assertThat(result.notInModel()).isEqualTo(1);
        assertThat(result.model().bounds()).isEqualTo(new Bounds(1, 1, 1, 1, 1, 1));
        assertThatThrownBy(() -> service.editBlocks(
                        WORLD, LAYER, "typo", false, List.of(), List.of(new BlockPosition(2, 1, 1)), 0))
                .hasMessageContaining("Model not found");
    }

    @Test
    void replacedBlockKeepsItsServerInfo() {
        LayerBlock door = block(1, 1, 1, "wall");
        door.getBlock()
                .setMetadata(de.mhus.nimbus.generated.types.BlockMetadata.builder()
                        .server(Map.of("action", "door"))
                        .build());
        draft("hut", door, block(2, 1, 1, "wall"));
        var position = new BlockPosition(1, 1, 1);

        var kept = service.editBlocks(
                WORLD,
                LAYER,
                "hut",
                false,
                List.of(new BlockPlacement(position, "n:stairs", null, null, null)),
                List.of(),
                0);
        var dropped = service.editBlocks(
                WORLD,
                LAYER,
                "hut",
                false,
                List.of(new BlockPlacement(position, "n:stairs", null, null, null, null, true)),
                List.of(),
                0);

        assertThat(kept.infoKept()).isEqualTo(1);
        assertThat(dropped.infoKept()).isZero();
    }

    @Test
    void draftsANewModelFromSingleBlocks() {
        var state = service.editBlocks(
                        WORLD,
                        LAYER,
                        "well",
                        true,
                        List.of(
                                new BlockPlacement(new BlockPosition(1, 5, 1), "n:stairs", null, null, null),
                                new BlockPlacement(new BlockPosition(3, 6, 1), "n:stairs", null, 90.0, null)),
                        List.of(),
                        0)
                .model();

        assertThat(state.bounds()).isEqualTo(new Bounds(1, 5, 1, 3, 6, 1));
        assertThat(state.pendingBlocks()).isEqualTo(2);
        assertThat(drafted("well"))
                .extracting(block -> block.getBlock().getPosition())
                .containsExactly(vector(1, 5, 1), vector(3, 6, 1));
    }

    @Test
    void aNewModelNeedsAFreeNameAndKnownBlocks() {
        draft("hut", block(1, 1, 1, "wall"));
        var wall = new BlockPlacement(new BlockPosition(1, 1, 1), "n:stairs", null, null, null);
        var typo = new BlockPlacement(new BlockPosition(1, 1, 1), "n:typo", null, null, null);

        for (String used : List.of("hut", "mill")) {
            assertThatThrownBy(() -> service.editBlocks(WORLD, LAYER, used, true, List.of(wall), List.of(), 0))
                    .hasMessageContaining("name already");
        }
        assertThatThrownBy(() -> service.editBlocks(WORLD, LAYER, " ", true, List.of(wall), List.of(), 0))
                .hasMessageContaining("name is required");
        assertThatThrownBy(() -> service.editBlocks(WORLD, LAYER, "well", true, List.of(), List.of(), 0))
                .hasMessageContaining("at least one block");
        assertThatThrownBy(() -> service.editBlocks(WORLD, LAYER, "well", true, List.of(typo), List.of(), 0))
                .hasMessageContaining("n:typo");
        assertThatThrownBy(() -> service.editBlocks(WORLD, LAYER, "well", true, List.of(wall, wall), List.of(), 0))
                .hasMessageContaining("more than once");
        verify(draftService, never()).write(any(), anyInt(), any(), any());
    }

    @Test
    void draftsBlockChangesOfTheModelAndItsName() {
        draft("mill", block(1, 1, 1, "wall"));

        assertThatThrownBy(() -> service.move(WORLD, LAYER, "mill", 1, null, null, null))
                .hasMessageContaining("uncommitted");
        assertThatThrownBy(() -> service.remove(WORLD, LAYER, "mill")).hasMessageContaining("uncommitted");
        assertThatThrownBy(() -> service.place(
                        WORLD,
                        LAYER,
                        PlaceRequest.builder()
                                .prefab("mill")
                                .name("mill")
                                .x(0)
                                .y(0)
                                .z(0)
                                .build()))
                .hasMessageContaining("name already");
    }

    @Test
    void refusesUnknownBlockTypesAndContradictions() {
        var position = new BlockPosition(1, 1, 1);
        assertThatThrownBy(() -> service.editBlocks(
                        WORLD,
                        LAYER,
                        "mill",
                        false,
                        List.of(new BlockPlacement(position, "n:typo", null, null, null)),
                        List.of(),
                        null))
                .hasMessageContaining("n:typo");
        assertThatThrownBy(() -> service.editBlocks(
                        WORLD,
                        LAYER,
                        "mill",
                        false,
                        List.of(new BlockPlacement(position, "n:stairs", null, null, null)),
                        List.of(position),
                        null))
                .hasMessageContaining("more than once");
        verify(draftService, never()).write(any(), anyInt(), any(), any());
    }

    @Test
    void searchesPrefabsAndOffersKindsIfNothingMatches() {
        var found = service.searchPrefabs(WORLD, new PrefabFilter("old", "Windmill", null, 12, 20), 10);
        assertThat(found.prefabs())
                .extracting(ModelEditService.PrefabInfo::prefab)
                .containsExactly("mill");
        assertThat(found.kinds()).isNull();

        var nothing = service.searchPrefabs(WORLD, new PrefabFilter(null, null, null, 11, null), 10);
        assertThat(nothing.total()).isZero();
        assertThat(nothing.kinds()).containsExactly("windmill");
    }

    private void draft(String model, LayerBlock... blocks) {
        Map<Vector3Int, LayerBlock> byPosition = new HashMap<>();
        for (LayerBlock block : blocks) {
            byPosition.put(block.getBlock().getPosition(), block);
        }
        lenient().when(draftService.findBlocks(any(), eq(0), eq(model))).thenReturn(byPosition);
        lenient().when(draftService.findBlocksByModel(any(), eq(0))).thenReturn(Map.of(model, List.of(blocks)));
    }

    private Collection<LayerBlock> drafted(String model) {
        verify(draftService).write(any(), eq(0), eq(model), drafted.capture());
        return drafted.getValue();
    }

    private void ground(Map<GroundColumn, GroundLevel> levels) {
        when(surveyService.groundLevels(any(), eq(0), any())).thenReturn(levels);
    }

    private static GroundLevel level(int height) {
        return new GroundLevel(height, false);
    }

    private static PlaceRequest.PlaceRequestBuilder onGround() {
        return PlaceRequest.builder().prefab("mill").x(0).z(0);
    }

    private static WLayer layer(String worldId, String layerDataId) {
        return WLayer.builder()
                .worldId(worldId)
                .name(LAYER)
                .layerDataId(layerDataId)
                .layerType(LayerType.MODEL)
                .epoches(List.of(0))
                .build();
    }

    private static LayerBlock block(int x, int y, int z, String type) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(vector(x, y, z))
                        .blockTypeId(type)
                        .build())
                .build();
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }

    @Test
    void anExtentMovesTheCornersOfASlab() {
        Block slab = ModelEditService.toBlock(new BlockPlacement(
                new BlockPosition(1, 2, 3),
                "n:slab",
                null,
                null,
                null,
                new ModelEditService.VerticalExtent(0.5, 1),
                false));

        assertThat(slab.getOffsets()).hasSize(24);
        assertThat(slab.getOffsets().subList(0, 6)).containsExactly(0f, 0.5f, 0f, 0f, 0.5f, 0f);
        assertThat(slab.getOffsets().subList(12, 24)).containsOnly(0f);
        assertThatThrownBy(() -> new ModelEditService.VerticalExtent(0.5, 0.5)).hasMessageContaining("low < high");
    }
}
