package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.util.ReflectionTestUtils;

/** Models and their references written to the terrain of a MODEL layer. */
@ExtendWith(MockitoExtension.class)
class ModelTerrainTest {

    private static final String WORLD = "earth:town";
    private static final String REGION = "@region:earth";
    private static final String LAYER = "data1";

    @Mock
    private WLayerRepository layerRepository;

    @Mock
    private WLayerModelRepository modelRepository;

    @Mock
    @SuppressWarnings("unused") // injected
    private WLayerTerrainRepository terrainRepository;

    @Mock
    @SuppressWarnings("unused") // injected
    private WLayerTerrainChangeService terrainChangeService;

    @Mock
    private WWorldService worldService;

    @Mock
    @SuppressWarnings("unused") // injected
    private WDirtyChunkService dirtyChunkService;

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private WorldRedisLockService lockService;

    @InjectMocks
    private WLayerService injected;

    private WLayerService service;

    private final Map<String, WLayerModel> models = new LinkedHashMap<>();
    /** Chunk key to "x,y,z" to block type. */
    private final Map<String, Map<String, String>> terrain = new TreeMap<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(injected, "modelResolver", new LayerModelResolver(modelRepository));
        lenient().when(lockService.acquireGenericLock(any(), any())).thenReturn("token");
        ReflectionTestUtils.setField(injected, "writeLock", new LayerWriteLock(lockService));
        service = spy(injected);

        WWorld world = mock(WWorld.class);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        lenient().when(world.getPublicData()).thenReturn(info);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        WLayer layer = WLayer.builder()
                .worldId(WORLD)
                .layerDataId(LAYER)
                .name("houses")
                .layerType(LayerType.MODEL)
                .build();
        lenient()
                .when(layerRepository.findByWorldIdAndLayerDataId(WORLD, LAYER))
                .thenReturn(Optional.of(layer));

        lenient()
                .when(modelRepository.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(models.get(call.<String>getArgument(0))));
        lenient()
                .when(modelRepository.findByWorldIdAndName(anyString(), anyString()))
                .thenAnswer(call -> models.values().stream()
                        .filter(model -> model.getWorldId().equals(call.getArgument(0))
                                && model.getName().equals(call.getArgument(1)))
                        .toList());
        lenient()
                .doAnswer(call -> models.remove(call.<String>getArgument(0)))
                .when(modelRepository)
                .deleteById(any());
        lenient()
                .doAnswer(call -> {
                    Document query = call.<Query>getArgument(0).getQueryObject();
                    Document set = call.<Update>getArgument(1).getUpdateObject().get("$set", Document.class);
                    models.get(query.getString("_id")).setTerrainChunks(set.getList("terrainChunks", String.class));
                    return null;
                })
                .when(mongoTemplate)
                .updateFirst(any(), any(Update.class), eq(WLayerModel.class));

        lenient()
                .doAnswer(call -> Optional.ofNullable(models.get(call.<String>getArgument(0))))
                .when(service)
                .findModelSummaryById(any());
        lenient()
                .doAnswer(call -> models.values().stream()
                        .filter(model -> LAYER.equals(model.getLayerDataId()))
                        .toList())
                .when(service)
                .listModelSummaries(LAYER);
        lenient().doAnswer(call -> List.copyOf(terrain.keySet())).when(service).findTerrainChunkKeys(WORLD, LAYER);
        lenient()
                .doAnswer(call -> terrain.remove(call.<String>getArgument(2)) != null)
                .when(service)
                .deleteTerrainChunkSilent(eq(WORLD), eq(LAYER), any());
        lenient()
                .doAnswer(call -> {
                    Map<String, String> blocks = new TreeMap<>();
                    call.<LayerChunkData>getArgument(3)
                            .getBlocks()
                            .forEach(block -> blocks.put(
                                    key(block.getBlock()), block.getBlock().getBlockTypeId()));
                    terrain.put(call.getArgument(2), blocks);
                    return null;
                })
                .when(service)
                .saveTerrainChunk(eq(WORLD), eq(LAYER), any(), any());
    }

    @Test
    void writesReferencedHouseAndKeepsItWhenABlockIsEdited() {
        prefab("house", block(0, 0, 0, "wall"), block(1, 0, 0, "door"));
        WLayerModel placed = placed("mill", "house", 5, 5);

        assertThat(service.transferModelToTerrain("mill", true)).isEqualTo(1);
        assertThat(terrain).containsOnlyKeys("0:0");
        assertThat(terrain.get("0:0")).containsOnly(Map.entry("5,0,5", "wall"), Map.entry("6,0,5", "door"));

        placed.setContent(List.of(block(1, 0, 0, "window")));
        service.recreateTerrainForModels(WORLD, LAYER, Set.of("mill"), true);

        assertThat(terrain.get("0:0")).containsOnly(Map.entry("5,0,5", "wall"), Map.entry("6,0,5", "window"));
    }

    @Test
    void movingAndRotatingLeavesNothingBehind() {
        prefab("house", block(0, 0, 0, "wall"), block(1, 0, 0, "door"));
        WLayerModel placed = placed("mill", "house", 5, 5);
        service.transferModelToTerrain("mill", false);

        placed.setMountX(40);
        placed.setRotation(1);
        service.transferModelToTerrain("mill", false);

        assertThat(terrain).containsOnlyKeys("2:0");
        assertThat(terrain.get("2:0")).containsOnly(Map.entry("40,0,5", "wall"), Map.entry("40,0,6", "door"));
        assertThat(placed.getTerrainChunks()).containsExactly("2:0");
    }

    @Test
    void cleansUpAfterModelsWithUnknownChunks() {
        prefab("house", block(0, 0, 0, "wall"));
        WLayerModel placed = placed("mill", "house", 40, 0);
        placed.setTerrainChunks(null);
        terrain.put("0:0", Map.of("5,0,5", "wall"));

        service.transferModelToTerrain("mill", false);

        assertThat(terrain).containsOnlyKeys("2:0");
        assertThat(placed.getTerrainChunks()).containsExactly("2:0");
    }

    @Test
    void removingAModelKeepsItsNeighbours() {
        prefab("house", block(0, 0, 0, "wall"));
        placed("mill", "house", 5, 5);
        placed("barn", "house", 7, 5);
        service.recreateModelBasedLayer(WORLD, LAYER, false);

        assertThat(service.removeModel("mill", false)).isTrue();
        assertThat(terrain.get("0:0")).containsOnly(Map.entry("7,0,5", "wall"));

        service.removeModel("barn", false);
        assertThat(terrain).isEmpty();
    }

    @Test
    void survivesCircularAndMissingReferences() {
        prefab("a", block(0, 0, 0, "wall")).setReferenceModelId(REGION + "/b");
        prefab("b", block(1, 0, 0, "door")).setReferenceModelId(REGION + "/a");
        placed("mill", "a", 0, 0);
        placed("ruin", "missing", 3, 0).setContent(List.of(block(0, 0, 0, "stone")));

        service.recreateModelBasedLayer(WORLD, LAYER, false);

        assertThat(terrain.get("0:0"))
                .containsOnly(Map.entry("0,0,0", "wall"), Map.entry("1,0,0", "door"), Map.entry("3,0,0", "stone"));
    }

    @Test
    void findsReferencedBlocksAtTheirWorldPosition() {
        prefab("house", block(1, 0, 0, "door"));
        WLayerModel placed = placed("mill", "house", 5, 5);
        placed.setRotation(1);
        LayerModelResolver realResolver = new LayerModelResolver(modelRepository);
        service.transferModelToTerrain("mill", false);

        assertThat(realResolver.findBlock(placed, 5, 0, 6)).isPresent();
        assertThat(realResolver.findBlock(placed, 6, 0, 5)).isEmpty();
    }

    @Test
    void refusesToMoveTheCenterOfAReferencingModel() {
        placed("mill", "house", 5, 5);

        assertThatThrownBy(() -> service.manualAdjustCenter("mill", 1, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void modelsInOtherChunksAreNotLoaded() {
        prefab("house", block(0, 0, 0, "wall"));
        placed("mill", "house", 5, 5);
        placed("barn", "house", 7, 5);
        placed("castle", "house", 40, 5);
        service.recreateModelBasedLayer(WORLD, LAYER, false);
        clearInvocations(modelRepository);

        service.transferModelToTerrain("mill", false);

        verify(modelRepository, never()).findById("castle");
        assertThat(terrain).containsOnlyKeys("0:0", "2:0");
        assertThat(terrain.get("0:0")).containsOnly(Map.entry("5,0,5", "wall"), Map.entry("7,0,5", "wall"));
    }

    @Test
    void changesOfModelsHoldTheLockOfTheLayer() {
        prefab("house", block(0, 0, 0, "wall"));
        placed("mill", "house", 5, 5);
        String key = "layer-write:" + WORLD + ":" + LAYER;
        when(modelRepository.save(any())).thenAnswer(call -> call.getArgument(0));

        service.updateModel("mill", model -> verify(lockService, never()).releaseGenericLock(any(), any()));
        verify(lockService).releaseGenericLock(key, "token");

        service.transferModelToTerrain("mill", false);
        service.removeModel("mill", false);
        verify(lockService, times(3)).acquireGenericLock(eq(key), any());
        verify(lockService, times(3)).releaseGenericLock(key, "token");
    }

    private WLayerModel prefab(String name, LayerBlock... blocks) {
        return add(name, REGION, "prefabs", 0, 0, null, List.of(blocks));
    }

    private WLayerModel placed(String name, String prefab, int x, int z) {
        return add(name, WORLD, LAYER, x, z, REGION + "/" + prefab, List.of());
    }

    private WLayerModel add(
            String name, String worldId, String layer, int x, int z, String reference, List<LayerBlock> content) {
        WLayerModel model = WLayerModel.builder()
                .id(name)
                .name(name)
                .worldId(worldId)
                .layerDataId(layer)
                .mountX(x)
                .mountZ(z)
                .referenceModelId(reference)
                .content(content)
                .terrainChunks(new ArrayList<>())
                .build();
        models.put(name, model);
        return model;
    }

    private static LayerBlock block(int x, int y, int z, String type) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(Vector3Int.builder().x(x).y(y).z(z).build())
                        .blockTypeId(type)
                        .build())
                .build();
    }

    private static String key(Block block) {
        Vector3Int position = block.getPosition();
        return position.getX() + "," + position.getY() + "," + position.getZ();
    }
}
