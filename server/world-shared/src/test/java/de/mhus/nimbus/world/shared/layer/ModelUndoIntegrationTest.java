package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.world.shared.edit.BlockUpdateService;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPlacement;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import de.mhus.nimbus.world.shared.layer.ModelEditService.PlaceRequest;
import de.mhus.nimbus.world.shared.layer.WLayerModelChange.Action;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

/** Undo depends on what the database returns for a stored snapshot, so it runs against a real one. */
@DataMongoTest
@Testcontainers
@Import(ModelUndoIntegrationTest.TestConfig.class)
class ModelUndoIntegrationTest {

    private static final String WORLD = "earth:town";
    private static final String EDITOR_WORLD = "earth:town::e-0";
    private static final String REGION = "@region:earth";
    private static final String LAYER = "structures";

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = WLayerRepository.class)
    @Import({
        WLayerService.class,
        LayerModelResolver.class,
        WLayerModelChangeService.class,
        WLayerTerrainChangeService.class,
        LayerWriteLock.class,
        ModelEditService.class,
        ModelSitePlanner.class,
        EditDraftService.class,
        WEditCacheService.class,
        WEditCacheDirtyService.class,
        ObjectMapper.class
    })
    static class TestConfig {}

    @Container
    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0").withExposedPorts(27017);

    @DynamicPropertySource
    static void setProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", mongoDBContainer::getReplicaSetUrl);
    }

    @MockitoBean
    private BlockUpdateService blockUpdateService;

    @MockitoBean
    private WorldRedisLockService lockService;

    @MockitoBean
    private WDirtyChunkService dirtyChunkService;

    @MockitoBean
    private StorageService storageService;

    @MockitoBean
    private WWorldService worldService;

    @MockitoBean
    private WChunkService chunkService;

    @MockitoBean
    private GroundSurveyService surveyService;

    @MockitoBean
    private WBlockTypeService blockTypeService;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private WLayerService layerService;

    @Autowired
    private WLayerModelChangeService changeService;

    @Autowired
    private ModelEditService service;

    @Autowired
    private EditDraftService draftService;

    @Autowired
    private WEditCacheService cacheService;

    @BeforeEach
    void setUp() {
        mongoTemplate.getDb().drop();
        WWorld world = Mockito.mock(WWorld.class);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        when(world.getPublicData()).thenReturn(info);
        when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        WWorld editorWorld = Mockito.mock(WWorld.class);
        when(editorWorld.getWorldId()).thenReturn(EDITOR_WORLD);
        when(editorWorld.getChunkKey(anyInt(), anyInt()))
                .thenAnswer(call -> Math.floorDiv(call.<Integer>getArgument(0), 16) + ":"
                        + Math.floorDiv(call.<Integer>getArgument(1), 16));
        when(worldService.getByWorldId(EDITOR_WORLD)).thenReturn(Optional.of(editorWorld));
        StorageService.StorageInfo stored = Mockito.mock(StorageService.StorageInfo.class);
        when(stored.id()).thenReturn("stored");
        when(storageService.store(any(), any(), any(), any(), any())).thenReturn(stored);
        when(storageService.update(any(), any(), any(), any())).thenReturn(stored);
        when(blockTypeService.findByBlockId(any(), any())).thenReturn(Optional.of(new WBlockType()));

        when(lockService.acquireGenericLock(any(), any())).thenReturn("token");

        mongoTemplate.save(WLayer.builder()
                .worldId(WORLD)
                .name(LAYER)
                .layerDataId("town-data")
                .layerType(LayerType.MODEL)
                .build());
        mongoTemplate.save(WLayerModel.builder()
                .worldId(REGION)
                .name("mill")
                .layerDataId("region-data")
                .content(List.of(LayerBlock.builder()
                        .block(Block.builder()
                                .position(Vector3Int.builder().x(0).y(0).z(0).build())
                                .blockTypeId("wall")
                                .build())
                        .build()))
                .build());
    }

    @Test
    void undoesEveryChangeBackToTheEmptyLayer() {
        place();
        service.move(WORLD, LAYER, "mill", 40, null, null, 1);
        addRoof();
        service.remove(WORLD, LAYER, "mill");
        assertThat(chunks()).isEmpty();
        assertThat(service.listChanges(WORLD, LAYER, null))
                .extracting(ModelEditService.ChangeInfo::action)
                .containsExactly(Action.REMOVE, Action.EDIT, Action.MOVE, Action.PLACE);

        assertThat(undo().model().bounds()).isEqualTo(new Bounds(40, 0, 0, 40, 9, 0));
        assertThat(chunks()).containsExactly("2:0");
        assertThat(undo().model().bounds()).isEqualTo(new Bounds(40, 0, 0, 40, 0, 0));
        assertThat(undo().model().bounds()).isEqualTo(new Bounds(0, 0, 0, 0, 0, 0));
        assertThat(chunks()).containsExactly("0:0");
        assertThat(undo().model()).isNull();

        assertThat(chunks()).isEmpty();
        assertThat(service.listModels(WORLD, LAYER)).isEmpty();
        assertThatThrownBy(this::undo).hasMessageContaining("no change");
    }

    @Test
    void doesNotDiscardAChangeMadeElsewhereUnlessForced() throws InterruptedException {
        place();
        service.move(WORLD, LAYER, "mill", 40, null, null, null);
        Thread.sleep(2); // Changes are told apart by their time in milliseconds
        String id = layerService.getModelIds("town-data").getFirst();
        layerService.updateModel(id, model -> model.setMountY(5));

        assertThatThrownBy(this::undo).hasMessageContaining("elsewhere");
        assertThat(service.listModels(WORLD, LAYER).getFirst().y()).isEqualTo(5);

        assertThat(service.undo(WORLD, LAYER, null, true).model().y()).isZero();
    }

    @Test
    void draftsStayOutOfTheLayerUntilTheCommit() {
        service.place(
                WORLD,
                LAYER,
                PlaceRequest.builder().prefab("mill").x(0).y(0).z(0).build());

        assertThat(service.listModels(WORLD, LAYER)).isEmpty();
        assertThat(chunks()).isEmpty();
        assertThat(service.listChanges(WORLD, LAYER, null)).isEmpty();
        var draft = draftService.list(WORLD, 0).getFirst();
        assertThat(draft.model()).isEqualTo("mill");
        assertThat(draft.blocks()).isEqualTo(1);
        assertThat(draftService.list(WORLD, 1)).isEmpty();
        assertThat(cacheService.countByBaseWorldIdAndLayerDataId(WORLD, "town-data"))
                .isEqualTo(1);

        commit();
        assertThat(draftService.list(WORLD, 0)).isEmpty();
        assertThat(service.listModels(WORLD, LAYER).getFirst().name()).isEqualTo("mill");
        assertThat(chunks()).containsExactly("0:0");
        assertThatThrownBy(this::commit).hasMessageContaining("No uncommitted blocks");
    }

    @Test
    void theCommitCreatesAModelThatWasBuiltFromSingleBlocks() {
        service.editBlocks(WORLD, LAYER, "well", true, List.of(wall(2, 5, 2), wall(4, 5, 2)), List.of(), null);
        service.editBlocks(
                WORLD, LAYER, "well", false, List.of(wall(3, 7, 2)), List.of(new BlockPosition(4, 5, 2)), null);
        assertThat(service.listModels(WORLD, LAYER)).isEmpty();

        commit();

        assertThat(service.listModels(WORLD, LAYER).getFirst().name()).isEqualTo("well");
        assertThat(chunks()).containsExactly("0:0");
        assertThat(service.move(WORLD, LAYER, "well", null, null, null, 0).bounds())
                .isEqualTo(new Bounds(2, 5, 2, 3, 7, 2));
        undo();
        assertThat(undo().model()).isNull();
        assertThat(chunks()).isEmpty();
    }

    @Test
    void renamesADraftBeforeTheCommit() {
        service.editBlocks(WORLD, LAYER, "test", true, List.of(wall(2, 5, 2)), List.of(), null);

        assertThat(service.rename(WORLD, LAYER, "test", "well")).isEqualTo(1);

        assertThat(draftService.list(WORLD, 0))
                .extracting(EditDraftService.DraftInfo::model)
                .containsExactly("well");
        assertThat(service.listChanges(WORLD, LAYER, null)).isEmpty();
        commit();
        assertThat(service.listModels(WORLD, LAYER).getFirst().name()).isEqualTo("well");
    }

    @Test
    void renamesAModelWithItsDraftAndUndoesIt() {
        place();
        addDraft("mill");
        assertThat(service.rename(WORLD, LAYER, "mill", "windmill")).isEqualTo(1);

        assertThat(service.listModels(WORLD, LAYER).getFirst().name()).isEqualTo("windmill");
        assertThat(draftService.list(WORLD, 0).getFirst().model()).isEqualTo("windmill");
        assertThat(chunks()).containsExactly("0:0");
        assertThatThrownBy(() -> service.rename(WORLD, LAYER, "mill", "other")).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.rename(WORLD, LAYER, "windmill", "windmill"))
                .hasMessageContaining("name already");

        draftService.discard(WORLD, LAYER, "windmill", 0);
        service.editBlocks(WORLD, LAYER, "mill", true, List.of(wall(9, 5, 9)), List.of(), null);
        commit();
        assertThatThrownBy(() -> service.undo(WORLD, LAYER, "windmill", false))
                .hasMessageContaining("Another model has the name");
        service.remove(WORLD, LAYER, "mill");
        assertThat(service.undo(WORLD, LAYER, "windmill", false).model().name()).isEqualTo("mill");
    }

    private void addDraft(String model) {
        service.editBlocks(WORLD, LAYER, model, false, List.of(wall(0, 3, 0)), List.of(), null);
    }

    @Test
    void discardsTheDraftOfOneModelOnly() {
        for (String name : List.of("first", "second")) {
            service.place(
                    WORLD,
                    LAYER,
                    PlaceRequest.builder()
                            .prefab("mill")
                            .name(name)
                            .x(0)
                            .y(0)
                            .z(0)
                            .build());
        }

        assertThat(draftService.discard(WORLD, LAYER, "first", 0)).isEqualTo(1);

        assertThat(draftService.list(WORLD, 0))
                .extracting(EditDraftService.DraftInfo::model)
                .containsExactly("second");
    }

    @Test
    void undoesTheLatestChangeOfOneModel() {
        place();
        service.place(
                WORLD,
                LAYER,
                PlaceRequest.builder()
                        .prefab("mill")
                        .name("second")
                        .x(3)
                        .y(0)
                        .z(0)
                        .build());
        commit();

        assertThat(service.undo(WORLD, LAYER, "mill", false).undone().action()).isEqualTo(Action.PLACE);

        assertThat(service.listModels(WORLD, LAYER))
                .extracting(ModelEditService.ModelInfo::name)
                .containsExactly("second");
    }

    @Test
    void keepsALimitedNumberOfChangesAndNoneOfADeletedLayer() {
        place();
        for (int x = 1; x <= WLayerModelChangeService.MAX_CHANGES_PER_LAYER; x++) {
            service.move(WORLD, LAYER, "mill", x, null, null, null);
        }

        assertThat(changeService.findChanges("town-data", null))
                .hasSize(WLayerModelChangeService.MAX_CHANGES_PER_LAYER)
                .allMatch(change -> change.getAction() == Action.MOVE);

        layerService.deleteByWorldId(WORLD);
        assertThat(changeService.findChanges("town-data", null)).isEmpty();
    }

    private void place() {
        service.place(
                WORLD,
                LAYER,
                PlaceRequest.builder().prefab("mill").x(0).y(0).z(0).build());
        commit();
    }

    private void addRoof() {
        service.editBlocks(
                WORLD,
                LAYER,
                "mill",
                false,
                List.of(new BlockPlacement(new BlockPosition(40, 9, 0), "roof", null, null, null)),
                List.of(),
                null);
        commit();
    }

    private void commit() {
        draftService.commit(WORLD, LAYER, 0);
    }

    private ModelEditService.UndoResult undo() {
        return service.undo(WORLD, LAYER, null, false);
    }

    private List<String> chunks() {
        return layerService.findTerrainChunkKeys(WORLD, "town-data");
    }

    private static BlockPlacement wall(int x, int y, int z) {
        return new BlockPlacement(new BlockPosition(x, y, z), "wall", null, null, null);
    }
}
