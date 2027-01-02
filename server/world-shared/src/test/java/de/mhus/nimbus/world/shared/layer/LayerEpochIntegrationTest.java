package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.edit.BlockUpdateService;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.WChunkInfo;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import de.mhus.nimbus.world.shared.world.WorldCopyHelper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

/** Layers that go on separately in later epochs or in a copy of the world. */
@DataMongoTest
@Testcontainers
@Import(LayerEpochIntegrationTest.TestConfig.class)
class LayerEpochIntegrationTest {

    private static final String WORLD = "earth:town";
    private static final String COPY = "earth:copy";
    private static final String NOW = "earth:town::e-0";
    private static final String LATER = "earth:town::e-1";

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = WLayerRepository.class)
    @Import({
        WLayerService.class,
        LayerModelResolver.class,
        WLayerModelChangeService.class,
        WLayerTerrainChangeService.class,
        LayerWriteLock.class,
        LayerDetachService.class,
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

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private WLayerService layerService;

    @Autowired
    private LayerDetachService detachService;

    @Autowired
    private EditDraftService draftService;

    @Autowired
    private WEditCacheDirtyService dirtyService;

    private WLayer flora;

    @BeforeEach
    void setUp() {
        mongoTemplate.getDb().drop();
        List.of(WORLD, NOW, LATER).forEach(this::world);
        StorageService.StorageInfo stored = mock(StorageService.StorageInfo.class);
        lenient().when(stored.id()).thenReturn("stored");
        when(storageService.store(any(), any(), any(), any(), any())).thenReturn(stored);
        when(storageService.update(any(), any(), any(), any())).thenReturn(stored);
        when(storageService.duplicate(anyString(), anyString())).thenReturn("copied");
        when(lockService.acquireGenericLock(any(), any())).thenReturn("token");

        flora = mongoTemplate.save(WLayer.builder()
                .worldId(WORLD)
                .name("flora")
                .title("Plants")
                .layerDataId("flora-data")
                .layerType(LayerType.MODEL)
                .epoches(List.of(0, 1))
                .build());
        mongoTemplate.save(WLayerModel.builder()
                .worldId(WORLD)
                .name("oak")
                .licenseType("CC0")
                .layerDataId("flora-data")
                .content(List.of(block(0, 0, 0)))
                .terrainChunks(List.of("0:0"))
                .build());
        mongoTemplate.save(WLayerTerrain.builder()
                .worldId(WORLD)
                .layerDataId("flora-data")
                .chunkKey("0:0")
                .storageId("stored")
                .build());
    }

    @Test
    void draftsOfTheLeavingEpochsGoWithTheCopy() {
        draft(0, 3);
        draft(1, 5);

        WLayer later = detachService.detach(WORLD, "flora", List.of(1), "flora-1");

        assertThat(draftService.list(WORLD, 0))
                .singleElement()
                .satisfies(info -> assertThat(info.layer()).isEqualTo("flora"));
        assertThat(draftService.list(WORLD, 1))
                .singleElement()
                .satisfies(info -> assertThat(info.layer()).isEqualTo("flora-1"));

        draftService.commit(WORLD, "flora", 1);

        assertThat(oakOf(later)).containsExactlyInAnyOrder(0, 5);
        assertThat(oakOf(flora)).containsExactly(0);
        assertThat(draftService.list(WORLD, 1)).isEmpty();
        assertThat(draftService.list(WORLD, 0)).hasSize(1);
    }

    @Test
    void blocksOfAnotherEpochAreNotCommitted() {
        detachService.detach(WORLD, "flora", List.of(1), "flora-1");
        draft(1, 5);

        assertThatThrownBy(() -> dirtyService.applyChanges(LATER, "flora-data")).hasMessageContaining("epoch 1");
        dirtyService.markLayerDirty(LATER, "flora-data");
        dirtyService.processEditCacheDirty();

        assertThat(oakOf(flora)).containsExactly(0);
        assertThat(dirtyService.isDirty(LATER, "flora-data")).isFalse();
        assertThat(draftService.list(WORLD, 1)).hasSize(1);
    }

    @Test
    void anEditorFindsTheLayerOfItsEpoch() {
        detachService.detach(WORLD, "flora", List.of(1), "flora-1");

        assertThat(layerService.findLayer(LATER, "flora").orElseThrow().getName())
                .isEqualTo("flora-1");
        assertThat(layerService.findLayer(NOW, "flora").orElseThrow().getName()).isEqualTo("flora");
        assertThat(layerService.findLayer(WORLD, "flora").orElseThrow().getName())
                .isEqualTo("flora");
    }

    @Test
    void aBlockOfAnOldChunkComesFromTheLayerOfTheEpoch() {
        detachService.detach(WORLD, "flora", List.of(1), "flora-1");
        when(chunkService.getChunkInfo(any(WorldId.class), anyString(), anyInt()))
                .thenReturn(Optional.of(WChunkInfo.builder()
                        .blockLayers(Map.of("0,0,0", "flora:oak"))
                        .build()));

        assertThat(layerService.findBlockOrigin(WORLD, 0, 0, 0, 1).layer().getName())
                .isEqualTo("flora-1");
        assertThat(layerService.findBlockOrigin(WORLD, 0, 0, 0, 0).layer().getName())
                .isEqualTo("flora");
    }

    @Test
    void aCopyOfTheWorldHasItsOwnLayers() {
        detachService.detach(WORLD, "flora", List.of(1), "flora-1");

        assertThat(layerService.duplicateToWorld(WORLD, COPY)).isEqualTo(2);

        WLayer copy = layerService.findLayer(COPY, "flora").orElseThrow();
        assertThat(copy.getEpoches()).containsExactly(0);
        assertThat(copy.getTitle()).isEqualTo("Plants");
        assertThat(copy.getLayerDataId()).isNotEqualTo("flora-data");
        assertThat(layerService
                        .findByWorldIdAndName(COPY, "flora", 1)
                        .orElseThrow()
                        .getOrigin())
                .isEqualTo("flora");
        assertThat(modelsOf(flora))
                .singleElement()
                .satisfies(model -> assertThat(model.getWorldId()).isEqualTo(WORLD));
        assertThat(modelsOf(copy)).singleElement().satisfies(model -> {
            assertThat(model.getWorldId()).isEqualTo(COPY);
            assertThat(model.getLicenseType()).isEqualTo("CC0");
            assertThat(model.getTerrainChunks()).containsExactly("0:0");
        });
        assertThat(mongoTemplate.find(
                        Query.query(Criteria.where("layerDataId").is(copy.getLayerDataId())), WLayerTerrain.class))
                .singleElement()
                .satisfies(terrain -> {
                    assertThat(terrain.getWorldId()).isEqualTo(COPY);
                    assertThat(terrain.getStorageId()).isEqualTo("copied");
                });
        assertThat(layerService.mapLayerDataIds(WORLD, COPY)).containsEntry("flora-data", copy.getLayerDataId());
    }

    @Test
    void aCopiedDocumentHasAllFields() {
        mongoTemplate.save(WHexGrid.builder()
                .worldId(WORLD)
                .position("1;2")
                .epoches(List.of(0, 1))
                .parameters(Map.of("biome", "forest"))
                .build());

        assertThat(WorldCopyHelper.copy(mongoTemplate, WHexGrid.class, WORLD, COPY))
                .isEqualTo(1);

        WHexGrid copy =
                mongoTemplate.findOne(Query.query(Criteria.where("worldId").is(COPY)), WHexGrid.class);
        assertThat(copy.getEpoches()).containsExactly(0, 1);
        assertThat(copy.getParameters()).containsEntry("biome", "forest");
        assertThat(copy.getCreatedAt()).isNotNull();
        assertThat(mongoTemplate.count(new Query(), WHexGrid.class)).isEqualTo(2);
    }

    private void world(String worldId) {
        WWorld world = mock(WWorld.class);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        lenient().when(world.getPublicData()).thenReturn(info);
        lenient().when(world.getWorldId()).thenReturn(worldId);
        lenient().when(world.getChunkKey(anyInt(), anyInt())).thenReturn("0:0");
        when(worldService.getByWorldId(worldId)).thenReturn(Optional.of(world));
    }

    private void draft(int epoch, int x) {
        draftService.write(flora, epoch, "oak", List.of(block(x, 0, 0)));
    }

    private List<WLayerModel> modelsOf(WLayer layer) {
        return mongoTemplate.find(
                Query.query(Criteria.where("layerDataId").is(layer.getLayerDataId())), WLayerModel.class);
    }

    /** The x coordinates of the blocks of the oak. */
    private List<Integer> oakOf(WLayer layer) {
        return modelsOf(layer).getFirst().getContent().stream()
                .map(block -> block.getBlock().getPosition().getX())
                .toList();
    }

    private static LayerBlock block(int x, int y, int z) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(Vector3Int.builder().x(x).y(y).z(z).build())
                        .blockTypeId("leaves")
                        .build())
                .build();
    }
}
