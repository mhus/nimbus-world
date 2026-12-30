package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.world.shared.edit.BlockUpdateService;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPlacement;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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

/** Undo compares stored blocks with loaded ones, so they go through a real database and real JSON. */
@DataMongoTest
@Testcontainers
@Import(GroundUndoIntegrationTest.TestConfig.class)
class GroundUndoIntegrationTest {

    private static final String WORLD = "earth:town";
    private static final String EDITOR_WORLD = "earth:town::e-0";
    private static final String LAYER = "ground";
    private static final String DATA = "town-data";

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = WLayerRepository.class)
    @Import({
        WLayerService.class,
        LayerModelResolver.class,
        WLayerModelChangeService.class,
        WLayerTerrainChangeService.class,
        LayerWriteLock.class,
        GroundEditService.class,
        TerrainCommitService.class,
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
    private WLayerTerrainChangeService changeService;

    @Autowired
    private GroundEditService service;

    @Autowired
    private TerrainCommitService commitService;

    @Autowired
    private EditDraftService draftService;

    @Autowired
    private WEditCacheDirtyService dirtyService;

    private final Map<String, byte[]> storage = new HashMap<>();

    @BeforeEach
    void setUp() {
        mongoTemplate.getDb().drop();
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        for (String id : List.of(WORLD, EDITOR_WORLD)) {
            WWorld world = Mockito.mock(WWorld.class);
            when(world.getWorldId()).thenReturn(id);
            when(world.getPublicData()).thenReturn(info);
            when(world.getChunkKey(anyInt(), anyInt()))
                    .thenAnswer(call -> Math.floorDiv(call.<Integer>getArgument(0), 16) + ":"
                            + Math.floorDiv(call.<Integer>getArgument(1), 16));
            when(worldService.getByWorldId(id)).thenReturn(Optional.of(world));
        }
        when(blockTypeService.findByBlockId(any(), any())).thenReturn(Optional.of(new WBlockType()));
        when(lockService.acquireGenericLock(any(), any())).thenReturn("token");
        when(storageService.store(any(), any(), any(), any(), any()))
                .thenAnswer(call -> stored("storage-" + storage.size(), call.getArgument(4)));
        when(storageService.update(any(), any(), any(), any()))
                .thenAnswer(call -> stored(call.getArgument(2), call.getArgument(3)));
        when(storageService.load(any()))
                .thenAnswer(call -> new ByteArrayInputStream(storage.get(call.<String>getArgument(0))));

        mongoTemplate.save(WLayer.builder()
                .worldId(WORLD)
                .name(LAYER)
                .layerDataId(DATA)
                .layerType(LayerType.GROUND)
                .baseGround(true)
                .enabled(true)
                .epoches(List.of(0))
                .build());
        Block slope = block(1, 60, 1, "grass");
        slope.setOffsets(List.of(0f, 0.2f, 0f));
        slope.setModifiers(Map.of("a.b", new BlockModifier()));
        save("0:0", slope, block(2, 60, 1, "grass"));
        save("1:0", block(16, 60, 1, "grass"));
    }

    @Test
    void commitsSomeBlocksAndKeepsTheOtherDrafts() {
        set(position(1, 60, 1), "road");
        set(position(2, 60, 1), "draft");
        WLayer layer = service.requireGroundLayer(WORLD, LAYER, 0);

        draftService.commit(
                layer, 0, null, Set.of(Vector3Int.builder().x(1).y(60).z(1).build()));
        dirtyService.processEditCacheDirty();

        assertThat(types()).containsEntry(position(1, 60, 1), "road").containsEntry(position(2, 60, 1), "grass");
        assertThat(draftService.findBlocks(layer, 0, "")).hasSize(1);
        assertThat(undo(false).restored()).isEqualTo(1);
        assertThat(types()).containsEntry(position(1, 60, 1), "grass");
        assertThat(draftService.findBlocks(layer, 0, "")).hasSize(1);
    }

    @Test
    void undoesCommitsBackToTheOriginalGround() {
        Set<LayerBlock> original = ground();
        set(position(1, 60, 1), "road");
        commit();
        service.editBlocks(
                WORLD,
                null,
                null,
                List.of(new BlockPlacement(position(1, 61, 1), "curb", null, 90.0, null)),
                List.of(position(16, 60, 1)));
        commit();
        assertThat(types()).containsEntry(position(1, 61, 1), "curb").doesNotContainKey(position(16, 60, 1));

        var history = service.listChanges(WORLD, null, null);
        assertThat(history.layer()).isEqualTo(LAYER);
        assertThat(history.changes()).hasSize(2);
        assertThat(history.changes().getFirst().chunks()).isEqualTo(2);
        assertThat(history.changes().getLast().bounds()).isEqualTo(new Bounds(1, 60, 1, 1, 60, 1));

        assertThat(undo(false).discarded()).isZero();
        assertThat(types()).containsEntry(position(1, 60, 1), "road").containsEntry(position(16, 60, 1), "grass");
        assertThat(types()).doesNotContainKey(position(1, 61, 1));

        assertThat(undo(false).restored()).isEqualTo(1);
        assertThat(ground()).isEqualTo(original);
        assertThatThrownBy(() -> undo(false)).hasMessageContaining("no change");
    }

    @Test
    void doesNotDiscardAChangeMadeElsewhereUnlessForced() {
        set(position(1, 60, 1), "road");
        set(position(16, 60, 1), "road");
        commit();
        save("0:0", block(1, 60, 1, "water"), block(3, 60, 1, "water"));

        assertThatThrownBy(() -> undo(false)).hasMessageContaining("1 of 2 blocks");
        assertThat(types()).containsEntry(position(1, 60, 1), "water").containsEntry(position(16, 60, 1), "road");

        assertThat(undo(true).discarded()).isEqualTo(1);
        assertThat(types())
                .containsEntry(position(1, 60, 1), "grass")
                .containsEntry(position(3, 60, 1), "water")
                .containsEntry(position(16, 60, 1), "grass");
    }

    @Test
    void replacesChunksAsOneCommit() {
        Set<LayerBlock> original = ground();
        WLayer layer = service.requireGroundLayer(WORLD, LAYER, 0);
        Map<String, LayerChunkData> chunks = Map.of(
                "0:0", chunk(block(1, 60, 1, "sand"), block(1, 59, 1, "sand")),
                "1:0", chunk(block(16, 60, 1, "grass")));

        assertThat(commitService.preview(layer, chunks).result())
                .isEqualTo(new TerrainCommitService.CommitResult(3, 1));
        assertThat(ground()).isEqualTo(original);
        assertThat(commitService.commit(layer, "flat:a", () -> chunks))
                .isEqualTo(new TerrainCommitService.CommitResult(3, 1));

        assertThat(types())
                .containsOnlyKeys(position(1, 60, 1), position(1, 59, 1), position(16, 60, 1))
                .containsEntry(position(1, 60, 1), "sand");
        assertThat(commitService.commit(layer, "flat:a", () -> chunks).blocks()).isZero();
        assertThat(undo(false).restored()).isEqualTo(3);
        assertThat(ground()).isEqualTo(original);
    }

    @Test
    void remembersTheColumnsThatUsersChanged() {
        Instant start = Instant.now().minusSeconds(1);
        Bounds area = new Bounds(0, 0, 0, 100, 0, 100);
        WLayer layer = service.requireGroundLayer(WORLD, LAYER, 0);
        set(position(1, 60, 1), "curb");
        commit();
        commitService.commit(layer, "flat:a", () -> Map.of("1:0", chunk(block(16, 60, 1, "sand"))));
        var expected = Set.of(new WLayerTerrainChangeService.TerrainColumn(1, 1));

        assertThat(changeService.findChangedColumns(DATA, start, area))
                .isEqualTo(new WLayerTerrainChangeService.ChangedColumns(expected, 1));
        assertThat(changeService
                        .findChangedColumns(DATA, start, new Bounds(50, 0, 0, 100, 0, 100))
                        .columns())
                .isEmpty();
        assertThat(changeService.findChangedColumns(DATA, Instant.now(), area).columns())
                .isEmpty();

        for (int i = 0; i < WLayerTerrainChangeService.MAX_COMMITS_PER_LAYER; i++) {
            String type = "type" + i;
            commitService.commit(layer, "flat:a", () -> Map.of("1:0", chunk(block(16, 60, 1, type))));
        }
        // Too old to be undone, but still known
        assertThat(changeService.findCommits(DATA)).hasSize(WLayerTerrainChangeService.MAX_COMMITS_PER_LAYER);
        assertThat(changeService.findChangedColumns(DATA, start, area).columns())
                .isEqualTo(expected);
    }

    @Test
    void doesNotReplaceBlocksBelowADraft() {
        WLayer layer = service.requireGroundLayer(WORLD, LAYER, 0);
        set(position(1, 60, 1), "curb");

        assertThatThrownBy(() -> commitService.commit(layer, "flat:a", () -> Map.of("0:0", chunk())))
                .hasMessageContaining("Uncommitted blocks");
        assertThat(types()).containsEntry(position(1, 60, 1), "grass");
        assertThat(changeService.findCommits(DATA)).isEmpty();
    }

    @Test
    void refusesToUndoBelowADraft() {
        set(position(1, 60, 1), "road");
        commit();
        set(position(1, 60, 1), "curb");

        assertThatThrownBy(() -> undo(true)).hasMessageContaining("Uncommitted blocks");

        draftService.discard(WORLD, LAYER, null, 0);
        assertThat(undo(false).restored()).isEqualTo(1);
    }

    @Test
    void finishesAnUndoThatFailedHalfway() {
        set(position(1, 60, 1), "road");
        set(position(16, 60, 1), "road");
        commit();
        save("1:0", block(16, 60, 1, "grass"));

        var result = undo(false);

        assertThat(result.restored()).isEqualTo(1);
        assertThat(result.discarded()).isZero();
        assertThat(types()).containsEntry(position(1, 60, 1), "grass");
    }

    @Test
    void theSchedulerDoesNotCommitDraftsMadeAfterACommitOfAnotherPod() {
        set(position(1, 60, 1), "road");
        dirtyService.markLayerDirty(EDITOR_WORLD, DATA);
        // The other pod commits while this one waits for the lock with an outdated queue
        when(lockService.acquireGenericLock(any(), any()))
                .thenAnswer(call -> {
                    commit();
                    set(position(2, 60, 1), "draft");
                    return "token";
                })
                .thenReturn("token");
        // The nested commit takes the second answer
        dirtyService.processEditCacheDirty();

        assertThat(types()).containsEntry(position(1, 60, 1), "road").containsEntry(position(2, 60, 1), "grass");
        assertThat(service.listChanges(WORLD, null, null).changes()).hasSize(1);
        assertThat(draftService.list(WORLD, 0)).hasSize(1);
    }

    @Test
    void waitsUntilAnotherPodHasWrittenTheLayer() {
        set(position(1, 60, 1), "road");
        when(lockService.acquireGenericLock(any(), any())).thenReturn(null, "token");

        commit();

        assertThat(types()).containsEntry(position(1, 60, 1), "road");
        verify(lockService, times(2)).acquireGenericLock(any(), any());
        verify(lockService).releaseGenericLock(any(), eq("token"));
    }

    @Test
    void keepsALimitedNumberOfCommitsAndNoneOfADeletedLayer() {
        for (int index = 0; index <= WLayerTerrainChangeService.MAX_COMMITS_PER_LAYER; index++) {
            set(position(1, 60, 1), "road" + index);
            commit();
        }

        assertThat(changeService.findCommits(DATA)).hasSize(WLayerTerrainChangeService.MAX_COMMITS_PER_LAYER);

        layerService.deleteLayer(WORLD, LAYER);
        assertThat(changeService.findCommits(DATA)).isEmpty();
    }

    private void set(BlockPosition position, String type) {
        service.editBlocks(WORLD, null, null, List.of(new BlockPlacement(position, type, null, null, null)), List.of());
    }

    private void commit() {
        draftService.commit(WORLD, LAYER, 0);
    }

    private GroundEditService.UndoResult undo(boolean force) {
        return service.undo(WORLD, null, null, force);
    }

    private void save(String chunkKey, Block... blocks) {
        layerService.saveTerrainChunk(WORLD, DATA, chunkKey, chunk(blocks));
    }

    private static LayerChunkData chunk(Block... blocks) {
        LayerChunkData data = new LayerChunkData();
        data.setBlocks(Stream.of(blocks)
                .map(block -> LayerBlock.builder().block(block).build())
                .toList());
        return data;
    }

    private Set<LayerBlock> ground() {
        return Stream.of("0:0", "1:0")
                .flatMap(key -> layerService.loadTerrainChunk(WORLD, DATA, key).orElseThrow().getBlocks().stream())
                .collect(Collectors.toSet());
    }

    private Map<BlockPosition, String> types() {
        return ground().stream()
                .map(LayerBlock::getBlock)
                .collect(Collectors.toMap(
                        block -> position(
                                block.getPosition().getX(),
                                block.getPosition().getY(),
                                block.getPosition().getZ()),
                        Block::getBlockTypeId));
    }

    private StorageService.StorageInfo stored(String id, InputStream content) throws IOException {
        storage.put(id, content.readAllBytes());
        StorageService.StorageInfo info = Mockito.mock(StorageService.StorageInfo.class);
        when(info.id()).thenReturn(id);
        return info;
    }

    private static BlockPosition position(int x, int y, int z) {
        return new BlockPosition(x, y, z);
    }

    private static Block block(int x, int y, int z, String type) {
        return Block.builder()
                .position(Vector3Int.builder().x(x).y(y).z(z).build())
                .blockTypeId(type)
                .build();
    }
}
