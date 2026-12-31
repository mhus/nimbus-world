package de.mhus.nimbus.world.generator.flat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.storage.StorageService;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.blocks.BridgeDrawService;
import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.FlatEditService.Operation;
import de.mhus.nimbus.world.generator.flat.manipulator.CompositionManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.CraterManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.FlatTerrainManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.HexEdgeBlendManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.HexEdgeResetManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.HexGridExpandManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.IslandsManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.LakesManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.ProtectBlendManipulator;
import de.mhus.nimbus.world.generator.flat.manipulator.SetMaterialManipulator;
import de.mhus.nimbus.world.generator.flat.water.LakeManipulator;
import de.mhus.nimbus.world.generator.flat.water.RiverManipulator;
import de.mhus.nimbus.world.generator.flora.PlantCatalogService;
import de.mhus.nimbus.world.shared.edit.BlockUpdateService;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.generator.WFlatService;
import de.mhus.nimbus.world.shared.generator.WFlatStepService;
import de.mhus.nimbus.world.shared.layer.EditDraftService;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.TerrainCommitService;
import de.mhus.nimbus.world.shared.layer.WDirtyChunkService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

/**
 * Exports, commits of users and undo depend on what is stored, so they go through a real database.
 *
 * <p>In this small world the ground ends at x = 34, that is the west side of hex 1;0.
 */
@DataMongoTest
@Testcontainers
@Import(FlatEditIntegrationTest.TestConfig.class)
class FlatEditIntegrationTest {

    private static final String WORLD = "earth:town";
    private static final String FLAT = "edit_0_1_0";
    private static final String GROUND_FLAT = "edit_0_0_0";
    private static final String DATA = "town-data";
    private static final String MODELS = "town-models";
    private static final String PLANTS = "town-plants";
    private static final int CHUNK = 16;
    private static final int HEX = 80;
    /** Hex 1;0 has its center at 70;0 and is 70 wide. */
    private static final int WEST_SIDE = 35;

    private static final int GROUND = 70;

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = {WLayer.class, WFlat.class})
    @ComponentScan(
            basePackageClasses = WLayer.class,
            useDefaultFilters = false,
            includeFilters =
                    @ComponentScan.Filter(
                            type = FilterType.REGEX,
                            pattern = ".*\\.(WLayerService|LayerModelResolver|WLayerModelChangeService"
                                    + "|ModelEditService|ModelSitePlanner|WLayerTerrainChangeService|LayerWriteLock|GroundEditService"
                                    + "|TerrainCommitService|EditDraftService|WEditCacheService"
                                    + "|WEditCacheDirtyService)"))
    @Import({
        WFlatService.class,
        WFlatStepService.class,
        FlatCreateService.class,
        FlatExportService.class,
        FlatProtectionService.class,
        FlatPlantService.class,
        PlantCleanupService.class,
        FlatManipulatorService.class,
        FlatEditService.class,
        GroundDrawService.class,
        BridgeDrawService.class,
        RiverManipulator.class,
        LakeManipulator.class,
        CompositionManipulator.class,
        CraterManipulator.class,
        FlatTerrainManipulator.class,
        HexEdgeBlendManipulator.class,
        HexEdgeResetManipulator.class,
        HexGridExpandManipulator.class,
        IslandsManipulator.class,
        LakesManipulator.class,
        ProtectBlendManipulator.class,
        SetMaterialManipulator.class,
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
    private PlantCatalogService plantCatalogService;

    @MockitoBean
    private GroundSurveyService surveyService;

    @MockitoBean
    private WBlockTypeService blockTypeService;

    @MockitoBean
    private WHexGridService hexGridService;

    @MockitoSpyBean
    private WLayerService layerService;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private WFlatService flatService;

    @Autowired
    private TerrainCommitService commitService;

    @Autowired
    private GroundEditService groundService;

    @Autowired
    private FlatEditService service;

    @Autowired
    private PlantCleanupService cleanupService;

    @Autowired
    private GroundDrawService drawService;

    @Autowired
    private EditDraftService draftService;

    @Autowired
    private BridgeDrawService bridgeService;

    private final Map<String, byte[]> storage = new HashMap<>();

    @BeforeEach
    void setUp() {
        mongoTemplate.getDb().drop();
        WorldInfo info = new WorldInfo();
        info.setChunkSize(CHUNK);
        info.setHexGridSize(HEX);
        WWorld world = new WWorld();
        world.setWorldId(WORLD);
        world.setPublicData(info);
        when(worldService.getByWorldId(any(String.class))).thenReturn(Optional.of(world));
        when(blockTypeService.findByBlockId(any(), any())).thenReturn(Optional.of(new WBlockType()));
        when(blockTypeService.findByBlockId(any(), eq("n:typo"))).thenReturn(Optional.empty());
        when(lockService.acquireGenericLock(any(), any())).thenReturn("token");
        when(storageService.store(any(), any(), any(), any(), any()))
                .thenAnswer(call -> stored("storage-" + storage.size(), call.getArgument(4)));
        when(storageService.update(any(), any(), any(), any()))
                .thenAnswer(call -> stored(call.getArgument(2), call.getArgument(3)));
        when(storageService.load(any()))
                .thenAnswer(call -> new ByteArrayInputStream(storage.get(call.<String>getArgument(0))));
        saveLayer("ground", DATA, LayerType.GROUND, true, 0);
        saveLayer("structures", MODELS, LayerType.MODEL, false, 0);
        List<LayerBlock> ground = new ArrayList<>();
        for (int x = -48; x < WEST_SIDE; x++) {
            for (int z = -80; z < 80; z++) {
                ground.add(block(x, GROUND, z, "n:clay"));
            }
        }
        save(DATA, ground);
    }

    private StorageService.StorageInfo stored(String id, InputStream data) throws IOException {
        storage.put(id, data.readAllBytes());
        return new StorageService.StorageInfo(id, 0, null, WORLD, "chunk", null, null);
    }

    private void saveLayer(String name, String data, LayerType type, boolean base, Integer... epoches) {
        mongoTemplate.save(WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerDataId(data)
                .layerType(type)
                .baseGround(base)
                .enabled(true)
                .epoches(List.of(epoches))
                .build());
    }

    @Test
    void opensAnEmptyHexSurroundedByTheWorld() {
        var info = open();

        assertThat(info.flatId()).isEqualTo(FLAT);
        assertThat(info.centerX()).isEqualTo(70);
        assertThat(info.surface()).isEmpty();
        assertThat(info.unshaped()).isPositive();
        assertThat(level(WEST_SIDE - 1, 0)).isEqualTo(GROUND);
        assertThat(column(WEST_SIDE - 1, 0)).isEqualTo(WFlat.MATERIAL_NOT_SET);
        assertThat(column(WEST_SIDE, 0)).isEqualTo(WFlat.MATERIAL_NOT_SET_MUTABLE);
        assertThat(column(70 + 34, 0)).isEqualTo(WFlat.MATERIAL_NOT_SET_MUTABLE);
        assertThat(column(70 + 35, 0)).isEqualTo(WFlat.MATERIAL_NOT_SET);
    }

    @Test
    void keepsFlatsOfDifferentLayersApart() {
        saveLayer("caves", "cave-data", LayerType.GROUND, false, 0);

        open();
        var other = service.open(WORLD, "caves", 0, 1, 0, false);

        assertThat(other.flatId()).isEqualTo(FLAT + "_caves");
        plane(60);
        assertThat(flat().getFlatId()).isEqualTo(FLAT);
    }

    @Test
    void appliesOperationsAsOneStepInsideOfTheHex() {
        open();

        var result = apply(
                operation("flat", Map.of("groundLevel", "60")),
                new Operation(
                        "set-material",
                        Map.of("material", "n:s", "fromLevel", "0", "toLevel", "255"),
                        new Area(70, 0, 5, 4),
                        0));

        assertThat(result.flat().unshaped()).isZero();
        assertThat(result.flat().surface()).containsEntry("n:s@s:default", 20);
        assertThat(result.flat().steps()).containsExactly("flat, set-material");
        assertThat(level(WEST_SIDE - 1, 0)).isEqualTo(GROUND);
        assertThat(service.undo(WORLD, FLAT, 5).flat().unshaped()).isPositive();
    }

    @Test
    void changesNothingIfAnOperationFails() {
        open();

        assertFails("fromLevel", operation("flat", Map.of()), operation("set-material", Map.of("material", "n:s")));
        assertFails("Unknown parameter height", operation("flat", Map.of("height", "3")));
        assertFails("inside of the flat", new Operation("flat", Map.of(), new Area(-500, 0, 5, 5), 0));
        assertFails(
                "Unknown block type: n:typo",
                operation("set-material", Map.of("material", "n:typo", "fromLevel", "0", "toLevel", "255")));
        assertFails("whole hex", new Operation("hex-edge-blend", Map.of(), new Area(60, 0, 5, 5), 0));
        assertFails("needs an area", new Operation("flat", Map.of(), null, 5));
        // Would unlock paths and the ground of the neighbors
        assertFails("Unknown operation", operation("hex-grid-expand", Map.of()));
        assertFails("not be part", operation("composition", Map.of("steps", "hex-grid-expand")));
        assertFails(
                "Unknown parameter size", operation("composition", Map.of("steps", "islands", "islands.size", "4")));

        assertThat(flat().getColumns()).doesNotContain(FlatMaterialService.GRASS);
        assertThat(open().steps()).isEmpty();
    }

    private void assertFails(String message, Operation... operations) {
        assertThatThrownBy(() -> apply(operations)).hasMessageContaining(message);
    }

    @Test
    void repeatsARandomResultWithItsSeed() {
        open();
        for (Operation operation :
                List.of(operation("islands", Map.of()), operation("composition", Map.of("steps", "islands,crater")))) {
            var first = apply(operation);
            byte[] levels = flat().getLevels().clone();
            service.undo(WORLD, FLAT, 1);

            apply(first.operations().getFirst());

            assertThat(flat().getLevels()).as(first.operations().toString()).isEqualTo(levels);
            service.undo(WORLD, FLAT, 1);
        }
    }

    @Test
    void runsOutTowardsTheBorderOfTheArea() {
        open();
        plane(40);

        apply(new Operation("flat", Map.of("groundLevel", "80"), new Area(50, -20, 40, 40), 10));

        assertThat(level(70, 0)).isEqualTo(80);
        assertThat(level(61, 0)).isEqualTo(80);
        assertThat(level(55, 0)).isBetween(55, 68);
        assertThat(level(50, 0)).isBetween(40, 42);
        assertThat(level(50, -20)).isEqualTo(40);
        assertThat(level(49, 0)).isEqualTo(40);
    }

    @Test
    void staysInsideOfTheArea() {
        open();
        plane(60);

        apply(new Operation("lakes", Map.of("seed", "1"), new Area(65, -5, 10, 10), 0));

        for (int x = 40; x < 100; x++) {
            for (int z = -15; z < 15; z++) {
                if (x < 65 || x >= 75 || z < -5 || z >= 5) {
                    assertThat(level(x, z)).isEqualTo(60);
                    assertThat(flat().getExtraBlocks().keySet())
                            .noneMatch(key -> key.startsWith("0/") || key.startsWith("1/"));
                }
            }
        }
        assertThat(level(70, 0)).isLessThan(60);
    }

    @Test
    void fillsLakesWithWaterUntilTheyAreReplaced() {
        open();
        // The sea of this world is at 60
        plane(90);
        apply(operation("lakes", Map.of("seed", "1", "mainLakeRadius", "12")));

        WFlat flat = flat();
        assertThat(flat.getExtraBlocks()).isNotEmpty().allSatisfy((key, water) -> {
            assertThat(water).startsWith("n:w");
            String[] position = key.split("/");
            assertThat(Integer.parseInt(position[2]))
                    .isGreaterThan(flat.getLevel(Integer.parseInt(position[0]), Integer.parseInt(position[1])))
                    .isLessThanOrEqualTo(90);
        });
        service.export(WORLD, FLAT, false, false);
        assertThat(blocks(70, 0)).containsValue("n:w");

        plane(80);
        assertThat(flat().getExtraBlocks()).isEmpty();
    }

    @Test
    void adaptsOnlyItsOwnSideOfTheEdge() {
        open();
        apply(
                operation("flat", Map.of("groundLevel", "40")),
                operation("hex-edge-blend", Map.of("width", "12", "randomness", "0")));

        assertThat(level(WEST_SIDE - 1, 0)).isEqualTo(GROUND);
        assertThat(level(WEST_SIDE, 0)).isBetween(GROUND - 1, GROUND);
        assertThat(level(WEST_SIDE + 6, 0)).isBetween(45, 67);
        assertThat(level(70, 0)).isEqualTo(40);
        // There is no neighbor in the east
        assertThat(level(70 + 34, 0)).isEqualTo(40);
    }

    @Test
    void ignoresTheHeightsBehindTheEdgeOfTheNeighbor() {
        List<LayerBlock> wall = new ArrayList<>();
        for (int z = -80; z < 80; z++) {
            for (int y = GROUND + 1; y <= GROUND + 40; y++) {
                wall.add(block(WEST_SIDE - 6, y, z, "n:clay"));
            }
        }
        save(DATA, wall);
        open();

        apply(operation("flat", Map.of("groundLevel", "40")), operation("hex-edge-blend", Map.of("width", "20")));

        for (int x = WEST_SIDE; x < 70; x++) {
            assertThat(level(x + 1, 0)).isBetween(40, level(x, 0));
        }
        assertThat(level(WEST_SIDE, 0)).isBetween(GROUND - 1, GROUND);
    }

    @Test
    void removesAWallAlongOneSide() {
        open();
        plane(50);
        service.set(WORLD, FLAT, List.of(change(WEST_SIDE, -20, 3, 40, 80, null), change(102, -20, 3, 40, 80, null)));

        apply(operation("hex-edge-reset", Map.of("width", "5", "sides", "west")));

        assertThat(level(WEST_SIDE, 0)).isEqualTo(50);
        assertThat(level(WEST_SIDE + 2, 0)).isEqualTo(50);
        assertThat(level(102, 0)).isEqualTo(80);
        assertThat(level(WEST_SIDE - 1, 0)).isEqualTo(GROUND);
        assertFails("Unknown side: UP", operation("hex-edge-reset", Map.of("sides", "up")));

        apply(operation("hex-edge-blend", Map.of("sides", "east, south-east")));
        assertThat(level(WEST_SIDE, 0)).isEqualTo(50);
        apply(operation("hex-edge-blend", Map.of("sides", "west")));
        assertThat(level(WEST_SIDE, 0)).isBetween(GROUND - 1, GROUND);
        // At the corner everything stays as it was, to fit to the other side
        assertThat(level(WEST_SIDE, 18)).isBetween(78, 80);
        assertThat(level(70, 38)).isEqualTo(50);
    }

    @Test
    void exportsAgainAndAgain() {
        open();
        plane(45);

        var preview = service.export(WORLD, FLAT, true, false);
        assertThat(preview.preview()).isTrue();
        assertThat(preview.blocks()).isPositive();
        assertThat(preview.blockers()).isEmpty();
        assertThat(blocks(WEST_SIDE, 0)).isEmpty();

        var result = service.export(WORLD, FLAT, false, false);
        assertThat(result.blocks()).isEqualTo(preview.blocks());
        assertThat(blocks(WEST_SIDE, 0)).containsKey(45);
        // The side of the higher neighbor is closed with its own block
        assertThat(blocks(WEST_SIDE - 1, 0))
                .containsKeys(45, 46, 69, 70)
                .doesNotContainKey(44)
                .containsEntry(65, "n:clay");
        assertThat(blocks(WEST_SIDE - 2, 0)).containsOnlyKeys(GROUND);
        // There is no neighbor in the east, so nothing is written there
        assertThat(blocks(70 + 34, 0)).isNotEmpty();
        assertThat(blocks(70 + 35, 0)).isEmpty();

        assertThat(service.export(WORLD, FLAT, false, false).blocks()).isZero();
        plane(65);
        result = service.export(WORLD, FLAT, false, false);
        assertThat(result.blocks()).isPositive();
        // Its own exports are nothing to protect
        assertThat(result.protectedColumns()).isZero();
        assertThat(blocks(70, 0)).containsKey(65);
        groundService.undo(WORLD, null, null, false);
        assertThat(blocks(70, 0)).containsKey(45).doesNotContainKey(65);
        assertThat(open().protectedColumns()).isZero();
    }

    @Test
    void continuesAfterAnExportThatFailedHalfway() {
        open();
        plane(60);
        int[] writes = new int[1];
        doAnswer(call -> {
                    if (++writes[0] == 5) {
                        throw new IllegalStateException("Disk full");
                    }
                    return call.callRealMethod();
                })
                .when(layerService)
                .saveTerrainChunk(any(), any(), any(), any());
        assertThatThrownBy(() -> service.export(WORLD, FLAT, false, false)).hasMessageContaining("Disk full");
        doCallRealMethod().when(layerService).saveTerrainChunk(any(), any(), any(), any());

        var result = service.export(WORLD, FLAT, false, false);

        assertThat(result.protectedColumns()).isZero();
        assertThat(result.blocks()).isPositive();
    }

    @Test
    void canStillChangeTheEdgeAfterTheExportOfANeighbor() {
        open();
        plane(80);
        service.export(WORLD, FLAT, false, false);

        String neighbor = service.open(WORLD, null, 0, 2, 0, false).flatId();
        service.apply(WORLD, neighbor, List.of(operation("flat", Map.of("groundLevel", "50"))));
        service.export(WORLD, neighbor, false, false);

        // The neighbor has closed the side of this hex
        assertThat(blocks(70 + 34, 0)).containsKey(51);
        assertThat(open().protectedColumns()).isZero();
    }

    @Test
    void keepsPathsThatWereBuiltAfterTheExport() {
        open();
        plane(60);
        service.export(WORLD, FLAT, false, false);
        buildPath();

        plane(75);
        // Not known before the world is read again
        assertThat(level(70, 0)).isEqualTo(75);
        var result = service.export(WORLD, FLAT, false, false);

        assertThat(result.protectedColumns()).isEqualTo(20);
        assertThat(result.userChanges()).isEqualTo(1);
        assertThat(blocks(70, 0)).containsEntry(63, "n:path").doesNotContainKey(75);
        assertThat(blocks(70, 1)).containsKeys(75, 63);

        apply(operation("protect-blend", Map.of()));
        assertThat(level(70, 0)).isEqualTo(63);
        assertThat(level(70, 1)).isEqualTo(63);
        assertThat(level(70, 5)).isBetween(66, 73);
        assertThat(level(70, 12)).isEqualTo(75);

        plane(50);
        service.export(WORLD, FLAT, false, false);
        // Its sides are closed down to the lower ground
        assertThat(blocks(70, 0)).containsEntry(63, "n:path").containsKeys(50, 55);
        service.undo(WORLD, FLAT, 3);
        assertThat(level(70, 1)).isEqualTo(60);
        assertThat(level(70, 0)).isEqualTo(63);
    }

    @Test
    void forgetsPathsThatWereTakenBack() {
        open();
        plane(60);
        service.export(WORLD, FLAT, false, false);
        buildPath();
        assertThat(open().protectedColumns()).isEqualTo(20);

        groundService.undo(WORLD, null, null, false);

        assertThat(open().protectedColumns()).isZero();
        assertThat(level(70, 0)).isEqualTo(60);
    }

    @Test
    void remembersPathsWhenTheProtectionIsSwitchedOnAgain() {
        open();
        plane(60);
        service.export(WORLD, FLAT, false, false);
        buildPath();
        service.export(WORLD, FLAT, false, false);

        var info = service.setProtection(WORLD, FLAT, false);
        assertThat(info.protection()).isFalse();
        assertThat(info.protectedColumns()).isZero();
        // They start with what is in the world
        assertThat(info.surface()).containsEntry("n:path", 20);
        assertThat(level(70, 0)).isEqualTo(63);

        assertThat(service.setProtection(WORLD, FLAT, true).protectedColumns()).isEqualTo(20);
        assertThat(service.undo(WORLD, FLAT, 1).flat().protection()).isFalse();
        assertThat(service.undo(WORLD, FLAT, 1).flat().protectedColumns()).isEqualTo(20);
    }

    @Test
    void replacesPathsWithoutProtection() {
        open();
        plane(60);
        service.export(WORLD, FLAT, false, false);
        buildPath();
        service.setProtection(WORLD, FLAT, false);
        plane(60);

        service.export(WORLD, FLAT, false, false);

        assertThat(blocks(70, 0)).containsKey(60).doesNotContainKey(63);
        assertThat(service.setProtection(WORLD, FLAT, true).protectedColumns()).isZero();
        buildPath();
        assertThat(open().protectedColumns()).isEqualTo(20);
    }

    @Test
    void leadsTheGroundToTheFootOfABridge() {
        open();
        plane(60);
        service.export(WORLD, FLAT, false, false);
        commitService.commit(layer(), null, () -> add(DATA, List.of(block(70, 70, 0, "n:deck"))));

        assertThat(open().protectedColumns()).isEqualTo(1);
        assertThat(level(70, 0)).isEqualTo(60);
        plane(55);
        service.export(WORLD, FLAT, false, false);
        assertThat(blocks(70, 0)).containsKeys(70, 60, 56).doesNotContainKeys(69, 65, 61);
    }

    @Test
    void keepsTheGroundOfBuildingsAsLongAsTheyExist() {
        open();
        plane(60);
        save(MODELS, List.of(block(70, 61, 3, "n:wall"), block(71, 62, 3, "n:roof")));
        // No ground below the house yet, so nothing to keep
        assertThat(open().protectedColumns()).isZero();
        service.export(WORLD, FLAT, false, false);

        assertThat(open().protectedColumns()).isEqualTo(2);
        plane(80);
        assertThat(level(70, 3)).isEqualTo(60);

        doReturn(List.of()).when(layerService).findTerrainChunkKeys(WORLD, MODELS);
        assertThat(open().protectedColumns()).isZero();
        plane(80);
        assertThat(level(70, 3)).isEqualTo(80);
    }

    @Test
    void doesNotChangeOtherEpochesUnlessIntended() {
        open();
        plane(60);
        WLayer shared = layer();
        shared.setEpoches(List.of(0, 1));
        mongoTemplate.save(shared);

        assertThat(service.export(WORLD, FLAT, true, false).blockers())
                .singleElement()
                .asString()
                .contains("epochs [1]");
        assertThatThrownBy(() -> service.export(WORLD, FLAT, false, false)).hasMessageContaining("epochs [1]");
        assertThat(service.export(WORLD, FLAT, false, true).blocks()).isPositive();
    }

    @Test
    void changesAFlatOneAfterTheOther() {
        open();
        when(lockService.acquireGenericLock(eq("flat-edit:" + WORLD + ":" + FLAT), any()))
                .thenReturn(null, "token");

        plane(60);

        assertThat(level(70, 0)).isEqualTo(60);
        verify(lockService, atLeast(2)).releaseGenericLock("flat-edit:" + WORLD + ":" + FLAT, "token");
    }

    @Test
    void doesNotTouchFlatsOfTheWorldGenerator() {
        assertThatThrownBy(() -> service.undo(WORLD, "genesis_1_0", 1)).hasMessageContaining("No flat to edit");
    }

    @Test
    void drawsThePartOfTheFlat() {
        open();

        var image = service.draw(WORLD, FLAT, new Area(40, 0, 20, 10), false);

        assertThat(image.getWidth()).isEqualTo(160);
        assertThat(image.getHeight()).isEqualTo(80);
        assertThat(service.profile(WORLD, FLAT, WEST_SIDE - 3, 0, WEST_SIDE, 0))
                .hasSize(4)
                .first()
                .isEqualTo(new FlatEditService.ProfileColumn(WEST_SIDE - 3, 0, GROUND, null, null));
    }

    @Test
    void startsWithTheGroundOfTheHex() {
        save(
                DATA,
                List.of(
                        block(3, GROUND + 1, 3, "n:w"),
                        block(5, GROUND + 6, 5, "n:deck"),
                        // Left over from the closed side of a neighbor
                        block(7, GROUND - 9, 7, "n:b"),
                        block(7, GROUND - 8, 7, "n:b")));

        var info = openGround(false);

        assertThat(info.unshaped()).isZero();
        assertThat(info.surface()).containsOnlyKeys("n:clay");
        assertThat(info.minLevel()).isEqualTo(GROUND);
        assertThat(info.maxLevel()).isEqualTo(GROUND);
        assertThat(service.export(WORLD, GROUND_FLAT, true, false))
                .returns(0, FlatEditService.ExportResult::blocks)
                .returns(0, FlatEditService.ExportResult::columns);

        service.apply(WORLD, GROUND_FLAT, List.of(operation("flat", Map.of("groundLevel", "60"))));
        service.undo(WORLD, GROUND_FLAT, 1);
        service.set(WORLD, GROUND_FLAT, List.of(change(0, 0, 10, 10, GROUND - 2, null)));
        service.export(WORLD, GROUND_FLAT, false, false);

        assertThat(blocks(5, 5)).containsOnly(Map.entry(GROUND - 2, "n:clay"), Map.entry(GROUND + 6, "n:deck"));
        assertThat(blocks(3, 3)).containsEntry(GROUND + 1, "n:w");
        assertThat(blocks(7, 7)).containsOnly(Map.entry(GROUND - 2, "n:clay"));
        // Its side is visible now
        assertThat(blocks(-1, 5)).containsOnlyKeys(GROUND, GROUND - 1, GROUND - 2);
    }

    @Test
    void leavesUntouchedGroundExactlyAsItIs() {
        List<Float> offsets = new ArrayList<>(Collections.nCopies(24, 0.3f));
        LayerBlock shaped = block(-20, GROUND + 1, 0, "n:clay");
        shaped.getBlock().setOffsets(offsets);
        LayerBlock near = block(2, GROUND + 1, 0, "n:clay");
        near.getBlock().setOffsets(offsets);
        save(DATA, List.of(shaped, near));
        openGround(false);
        service.set(WORLD, GROUND_FLAT, List.of(change(0, 0, 2, 2, 60, "n:s")));

        var result = service.export(WORLD, GROUND_FLAT, false, false);

        assertThat(result.columns()).isEqualTo(16);
        assertThat(offsets(-20, GROUND + 1, 0)).isEqualTo(offsets);
        assertThat(offsets(2, GROUND + 1, 0)).isNotEqualTo(offsets);
        assertThat(service.export(WORLD, GROUND_FLAT, true, false).columns()).isZero();
    }

    @Test
    void keepsPathsThatWereBuiltBeforeTheGroundWasRead() {
        commitService.commit(layer(), null, () -> add(DATA, List.of(block(0, GROUND + 1, 0, "n:path"))));

        var info = openGround(false);

        assertThat(info.protectedColumns()).isEqualTo(1);
        var result = service.set(WORLD, GROUND_FLAT, List.of(change(0, 0, 2, 1, 60, null)));
        assertThat(result.lockedColumns()).isEqualTo(1);
        assertThat(result.changedColumns()).isEqualTo(1);
        service.export(WORLD, GROUND_FLAT, false, false);
        assertThat(blocks(0, 0)).containsEntry(GROUND + 1, "n:path");
        assertThat(blocks(1, 0)).containsKey(60).doesNotContainKey(GROUND);
    }

    @Test
    void readsTheGroundAgain() {
        openGround(false);
        service.set(WORLD, GROUND_FLAT, List.of(change(0, 0, 3, 3, 60, "n:s")));
        service.export(WORLD, GROUND_FLAT, false, false);
        groundService.undo(WORLD, null, null, false);
        assertThat(openGround(false).surface()).containsEntry("n:s@s:default", 9);

        var info = openGround(true);

        assertThat(info.surface()).containsOnlyKeys("n:clay");
        assertThat(info.steps()).containsExactly("reload", "set");
        assertThat(service.export(WORLD, GROUND_FLAT, true, false).blocks()).isZero();
        assertThat(service.undo(WORLD, GROUND_FLAT, 1).flat().surface()).containsEntry("n:s@s:default", 9);
    }

    @Test
    void refusesInvalidColumns() {
        open();

        assertThatThrownBy(() -> service.set(WORLD, FLAT, List.of(change(70, 0, 1, 1, 60, null))))
                .hasMessageContaining("needs level and block");
        assertThatThrownBy(() -> service.set(WORLD, FLAT, List.of(change(70, 0, 1, 1, null, null))))
                .hasMessageContaining("Level or block");
        assertThatThrownBy(() -> service.set(WORLD, FLAT, List.of(change(70, 0, 1, 1, 300, "n:s"))))
                .hasMessageContaining("1 to 255");
        assertThatThrownBy(() -> service.set(
                        WORLD, FLAT, List.of(change(70, 0, 1, 1, 60, "n:s"), change(71, 0, 1, 1, 60, "n:typo"))))
                .hasMessageContaining("Unknown block type: n:typo");

        assertThat(open().surface()).isEmpty();
    }

    @Test
    void movesATreeAsAWhole() {
        // The trunk is next to the border of a chunk, the crown reaches over it and over the changed area
        List<LayerBlock> tree = new ArrayList<>(tree(15, GROUND, 0, "gf_0_0_oak_1"));
        // Not connected to the crown
        tree.add(plant(20, GROUND + 8, 0, "r:leaves", "gf_0_0_oak_1"));
        savePlants(tree);
        savePlants(tree(-20, GROUND, 0, "gf_0_0_oak_2"));
        Map<String, String> far = plants(-30, -10);

        // A slope: the crown is above other heights than the trunk
        var result = lower(change(14, -2, 3, 5, 60, null), change(17, -2, 6, 5, 64, null));

        assertThat(result.plants()).containsExactly(new FlatEditService.PlantResult("flora", 1, 0, 2 * tree.size()));
        Map<String, String> expected = new TreeMap<>();
        tree.forEach(
                block -> expected.put(key(block, GROUND - 60), block.getBlock().getBlockTypeId()));
        assertThat(plants(0, 40)).isEqualTo(expected);
        assertThat(plants(-30, -10)).isEqualTo(far);
        assertThat(service.export(WORLD, GROUND_FLAT, true, false).plants()).isEmpty();
    }

    @Test
    void movesThePlantsOfAGroupOnTheirOwn() {
        savePlants(List.of(
                plant(0, GROUND + 1, 0, "r:bush", "gf_0_0_bush_1"),
                plant(1, GROUND + 1, 0, "r:bush", "gf_0_0_bush_1"),
                plant(4, GROUND + 1, 0, "r:bush", "gf_0_0_bush_1")));
        List<LayerBlock> trees = new ArrayList<>(tree(0, GROUND, 20, "gf_0_0_oak_2"));
        trees.addAll(tree(8, GROUND, 20, "gf_0_0_oak_2"));
        savePlants(trees);

        var result = lower(change(1, 0, 1, 1, 65, null), change(8, 20, 1, 1, 66, null));

        assertThat(result.plants().getFirst().moved()).isEqualTo(2);
        assertThat(plants(-5, 10))
                .containsKeys("0/71/0", "1/66/0", "4/71/0", "0/71/20", "8/67/20")
                .doesNotContainKeys("1/71/0", "8/75/20");
    }

    @Test
    void removesPlantsThatCanNotGrowThereAnyMore() {
        seaLevel(GROUND + 6);
        List<LayerBlock> water = new ArrayList<>();
        for (int x = 0; x < 6; x++) {
            water.add(block(x, GROUND + 6, 0, "n:o"));
        }
        save(DATA, water);
        List<LayerBlock> plants = new ArrayList<>();
        for (int y = 1; y <= 4; y++) {
            plants.add(plant(0, GROUND + y, 0, "r:kelp", "gf_0_0_kelp_1"));
            plants.add(plant(1, GROUND + y, 0, "r:kelp", "gf_0_0_kelp_2"));
            plants.add(plant(2, GROUND + y, 0, "r:kelp", "gf_0_0_kelp_3"));
        }
        plants.add(plant(3, GROUND + 7, 0, "r:bush", "gf_0_0_shrub_4"));
        plants.add(plant(4, GROUND + 7, 0, "r:bush", "gf_0_0_shrub_5"));
        savePlants(plants);

        var result = lower(
                change(0, 0, 1, 1, GROUND + 9, null),
                change(1, 0, 1, 1, GROUND + 1, null),
                change(2, 0, 1, 1, GROUND + 3, null),
                change(3, 0, 1, 1, GROUND + 9, null),
                change(4, 0, 1, 1, GROUND + 2, null));

        assertThat(result.plants()).hasSize(1);
        assertThat(result.plants().getFirst().removed()).isEqualTo(2);
        assertThat(result.plants().getFirst().moved()).isEqualTo(2);
        assertThat(plants(0, 6)).containsOnlyKeys("1/72/0", "1/73/0", "1/74/0", "1/75/0", "3/80/0", "4/77/0");
    }

    @Test
    void leavesWhatIsNoGeneratedPlant() {
        savePlants(List.of(
                plant(0, GROUND + 1, 0, "r:bush", null),
                plant(1, GROUND + 1, 0, "r:bush", "garden"),
                plant(2, GROUND + 1, 0, "r:bush", "gf_0_0_bush_1")));

        lower(change(0, 0, 3, 1, 60, null));

        assertThat(plants(0, 3)).containsOnlyKeys("0/71/0", "1/71/0", "2/61/0");
        groundService.undo(WORLD, "flora", null, false);
        assertThat(plants(0, 3)).containsOnlyKeys("0/71/0", "1/71/0", "2/71/0");
    }

    @Test
    void doesNotMovePlantsOfOtherEpochesUnlessIntended() {
        savePlants(List.of(plant(0, GROUND + 1, 0, "r:bush", "gf_0_0_bush_1")));
        WLayer flora = layerService.findByWorldIdAndName(WORLD, "flora").orElseThrow();
        flora.setEpoches(List.of(0, 1));
        mongoTemplate.save(flora);
        openGround(false);
        service.set(WORLD, GROUND_FLAT, List.of(change(0, 0, 1, 1, 60, null)));

        assertThat(service.export(WORLD, GROUND_FLAT, true, false).blockers()).hasSize(1);
        assertThatThrownBy(() -> service.export(WORLD, GROUND_FLAT, false, false))
                .hasMessageContaining("Layer flora");

        assertThat(blocks(0, 0)).containsOnlyKeys(GROUND);
        service.export(WORLD, GROUND_FLAT, false, true);
        assertThat(plants(0, 1)).containsOnlyKeys("0/61/0");
    }

    @Test
    void removesPlantsThatStandOnTheWater() {
        List<LayerBlock> water = new ArrayList<>();
        for (int x = 0; x < 20; x++) {
            water.add(block(x, GROUND + 3, 0, "n:o"));
        }
        save(DATA, water);
        List<LayerBlock> palm = tree(15, GROUND + 3, 0, "gf_0_0_palm_tree_1");
        savePlants(palm);
        savePlants(tree(-10, GROUND, 0, "gf_0_0_palm_tree_2"));
        savePlants(List.of(
                plant(0, GROUND + 4, 0, "r:bush", "gf_0_0_dune_shrub_3"),
                plant(1, GROUND + 1, 0, "r:kelp", "gf_0_0_kelp_4"),
                plant(2, GROUND + 4, 0, "r:bush", null),
                plant(3, GROUND + 4, 0, "r:bush", "gf_ffffffff_0_dune_shrub_1"),
                plant(4, GROUND + 4, 0, "r:lily", "gf_0_0_water_lily_5")));
        when(plantCatalogService.findFloating(WORLD)).thenReturn(Set.of("water_lily"));
        var all = new PlantCleanupService.Selection(null, Set.of());
        var shrubs = new PlantCleanupService.Selection(new PlantCleanupService.Hex(-1, 0), Set.of("dune_shrub"));

        var preview = cleanupService.removeAfloat(WORLD, 0, all, true).getFirst();

        assertThat(preview.plants()).isEqualTo(Map.of("palm_tree", 1, "dune_shrub", 2));
        assertThat(preview.hexes()).isEqualTo(2);
        assertThat(plants(0, 5)).hasSize(5);
        assertThat(cleanupService
                        .removeAfloat(WORLD, 0, shrubs, false)
                        .getFirst()
                        .blocks())
                .isEqualTo(1);
        assertThat(plants(0, 5)).containsOnlyKeys("0/74/0", "1/71/0", "2/74/0", "4/74/0");
        assertThat(cleanupService.removeAfloat(WORLD, 0, all, false).getFirst().blocks())
                .isEqualTo(1 + palm.size());
        assertThat(plants(0, 40)).containsOnlyKeys("1/71/0", "2/74/0", "4/74/0");
        assertThat(plants(-20, 0)).hasSize(palm.size());
        assertThat(cleanupService.removeAfloat(WORLD, 0, all, false)).isEmpty();
        groundService.undo(WORLD, "flora", null, false);
        assertThat(plants(0, 40)).hasSize(4 + palm.size());
    }

    @Test
    void drawsARiverIntoTheWorldAsADraft() {
        editorInstance();
        savePlants(tree(-10, GROUND, 0, "gp_0_0_1_palm"));
        savePlants(tree(-10, GROUND, 40, "gp_0_0_2_palm"));
        save(MODELS, List.of(block(5, GROUND + 1, 0, "n:wall")));
        Map<Integer, String> before = blocks(-20, 0);

        var preview = drawService.draw(WORLD, river(true));
        assertThat(preview.waterColumns()).isPositive();
        assertThat(draftService.list(WORLD, 0)).isEmpty();
        var result = drawService.draw(WORLD, river(false));

        assertThat(result.drafted()).isEqualTo(preview.drafted());
        assertThat(result.parameters().get("points")).isEqualTo("-40;0;69 20;0;69");
        assertThat(result.replaced()).containsOnlyKeys("n:clay");
        assertThat(result.plants()).hasSize(1);
        assertThat(result.plants().getFirst().removed()).isEqualTo(1);
        assertThat(blocks(-20, 0)).isEqualTo(before);

        // A second operation continues with the draft
        var lake = drawService.draw(
                WORLD,
                new GroundDrawService.DrawRequest(
                        "lake",
                        Map.of("center", "20;0", "sizeX", "12", "seed", "1", "irregular", "0"),
                        null,
                        0,
                        false));
        assertThat(lake.parameters()).containsEntry("level", "69");
        assertThat(drawService.view(WORLD, null, 0, new Area(-40, -20, 60, 40), false))
                .isNotNull();

        draftService.commit(WORLD, "ground", 0);
        draftService.commit(WORLD, "flora", 0);
        assertThat(blocks(-20, 0))
                .containsEntry(69, "n:w")
                .containsEntry(66, "n:sa")
                .doesNotContainKey(GROUND);
        assertThat(blocks(5, 0)).containsEntry(GROUND, "n:clay").doesNotContainValue("n:w");
        assertThat(blocks(-20, 20)).containsOnlyKeys(GROUND);
        assertThat(plants(-20, 0))
                .hasSize(30)
                .allSatisfy((key, block) -> assertThat(key).matches(".*/(38|39|40|41|42)"));

        groundService.undo(WORLD, null, 0, false);
        assertThat(blocks(-20, 0)).isEqualTo(before);
    }

    private static GroundDrawService.DrawRequest river(boolean preview) {
        return new GroundDrawService.DrawRequest(
                "river", Map.of("points", "-40;0 20;0", "seed", "4", "curves", "0"), null, 0, preview);
    }

    @Test
    void drawsABridgeOverADraftedRiver() {
        editorInstance();
        drawService.draw(WORLD, river(false));

        var result = bridgeService.draw(WORLD, bridge().build());

        assertThat(result.waterColumns()).isPositive();
        // The water is at 69, so its surface is at 70
        assertThat(result.top()).isGreaterThanOrEqualTo(72.6);
        assertThat(result.slope()).isLessThanOrEqualTo(0.6);
        assertThat(draftService.list(WORLD, 0)).anyMatch(draft -> "bridge".equals(draft.model()));
        assertThatThrownBy(() ->
                        bridgeService.draw(WORLD, bridge().model("wet").fromZ(0).build()))
                .hasMessageContaining("in the water");
        assertThatThrownBy(() -> bridgeService.draw(
                        WORLD, bridge().model("steep").clearance(12).build()))
                .hasMessageContaining("steep");
    }

    private static BridgeDrawService.BridgeRequest.BridgeRequestBuilder bridge() {
        return BridgeDrawService.BridgeRequest.builder()
                .layer("structures")
                .model("bridge")
                .fromX(-20)
                .fromZ(-10)
                .toX(-18)
                .toZ(10)
                .block("n:planks")
                .railing("n:fence")
                .epoch(0);
    }

    /** Drafts belong to the instance of the editors. */
    private void editorInstance() {
        WWorld base = worldService.getByWorldId(WORLD).orElseThrow();
        WWorld instance = new WWorld();
        String id = WorldId.worldWithInstance(WORLD, "e-0");
        instance.setWorldId(id);
        instance.setPublicData(base.getPublicData());
        when(worldService.getByWorldId(id)).thenReturn(Optional.of(instance));
    }

    private FlatEditService.ExportResult lower(FlatEditService.ColumnChange... changes) {
        openGround(false);
        service.set(WORLD, GROUND_FLAT, List.of(changes));
        var preview = service.export(WORLD, GROUND_FLAT, true, false);
        var result = service.export(WORLD, GROUND_FLAT, false, false);
        assertThat(preview.blockers()).isEmpty();
        assertThat(result.plants()).isEqualTo(preview.plants());
        return result;
    }

    /** Trunk of 5 blocks with a crown of 5 x 5 at its upper end. */
    private static List<LayerBlock> tree(int x, int ground, int z, String group) {
        List<LayerBlock> blocks = new ArrayList<>();
        for (int y = 1; y <= 5; y++) {
            blocks.add(plant(x, ground + y, z, "r:log", group));
        }
        for (int offsetX = -2; offsetX <= 2; offsetX++) {
            for (int offsetZ = -2; offsetZ <= 2; offsetZ++) {
                blocks.add(plant(x + offsetX, ground + 6, z + offsetZ, "r:leaves", group));
            }
        }
        return blocks;
    }

    private static LayerBlock plant(int x, int y, int z, String type, String group) {
        LayerBlock block = block(x, y, z, type);
        block.setGroup(group);
        return block;
    }

    private void savePlants(List<LayerBlock> blocks) {
        if (layerService.findByWorldIdAndName(WORLD, "flora").isEmpty()) {
            saveLayer("flora", PLANTS, LayerType.GROUND, false, 0);
        }
        save(PLANTS, blocks);
    }

    /** Block types of all plants between two x by their position. */
    private Map<String, String> plants(int fromX, int toX) {
        Map<String, String> plants = new TreeMap<>();
        layerService.findTerrainChunkKeys(WORLD, PLANTS).stream()
                .flatMap(key -> layerService.loadTerrainChunk(WORLD, PLANTS, key).stream())
                .flatMap(chunk -> chunk.getBlocks().stream())
                .filter(block -> block.getBlock().getPosition().getX() >= fromX
                        && block.getBlock().getPosition().getX() < toX)
                .forEach(block -> plants.put(key(block, 0), block.getBlock().getBlockTypeId()));
        return plants;
    }

    private static String key(LayerBlock block, int lowered) {
        Vector3Int position = block.getBlock().getPosition();
        return position.getX() + "/" + (position.getY() - lowered) + "/" + position.getZ();
    }

    private void seaLevel(int level) {
        worldService.getByWorldId(WORLD).orElseThrow().setSeaLevel(level);
    }

    private static FlatEditService.ColumnChange change(
            int x, int z, int sizeX, int sizeZ, Integer level, String block) {
        return new FlatEditService.ColumnChange(new Area(x, z, sizeX, sizeZ), level, block);
    }

    /** Hex 0;0 is covered with ground. */
    private FlatEditService.FlatInfo openGround(boolean reload) {
        return service.open(WORLD, null, 0, 0, 0, reload);
    }

    private List<Float> offsets(int x, int y, int z) {
        return layerService.loadTerrainChunk(WORLD, DATA, chunkKey(x, z)).stream()
                .flatMap(chunk -> chunk.getBlocks().stream())
                .map(LayerBlock::getBlock)
                .filter(block -> block.getPosition().getX() == x
                        && block.getPosition().getY() == y
                        && block.getPosition().getZ() == z)
                .findFirst()
                .orElseThrow()
                .getOffsets();
    }

    private FlatEditService.FlatInfo open() {
        return service.open(WORLD, null, 0, 1, 0, false);
    }

    private FlatEditService.ApplyResult apply(Operation... operations) {
        return service.apply(WORLD, FLAT, List.of(operations));
    }

    private static Operation operation(String name, Map<String, String> parameters) {
        return new Operation(name, parameters, null, 0);
    }

    private void plane(int level) {
        apply(operation("flat", Map.of("groundLevel", String.valueOf(level))));
    }

    /** A user lays a path along z = 0, 3 blocks above the ground. */
    private void buildPath() {
        List<LayerBlock> path = new ArrayList<>();
        for (int x = 60; x < 80; x++) {
            path.add(block(x, 61, 0, "n:path"));
            path.add(block(x, 62, 0, "n:path"));
            path.add(block(x, 63, 0, "n:path"));
        }
        commitService.commit(layer(), null, () -> add(DATA, path));
    }

    private WLayer layer() {
        return layerService.findByWorldIdAndLayerDataId(WORLD, DATA).orElseThrow();
    }

    private WFlat flat() {
        return flatService.findByWorldAndFlatId(WORLD, FLAT);
    }

    private int level(int x, int z) {
        WFlat flat = flat();
        return flat.getLevel(x - flat.getMountX(), z - flat.getMountZ());
    }

    private int column(int x, int z) {
        WFlat flat = flat();
        return flat.getColumn(x - flat.getMountX(), z - flat.getMountZ());
    }

    /** Block types by height in the world. */
    private Map<Integer, String> blocks(int x, int z) {
        Map<Integer, String> blocks = new TreeMap<>();
        layerService.loadTerrainChunk(WORLD, DATA, chunkKey(x, z)).stream()
                .flatMap(chunk -> chunk.getBlocks().stream())
                .map(LayerBlock::getBlock)
                .filter(block ->
                        block.getPosition().getX() == x && block.getPosition().getZ() == z)
                .forEach(block -> blocks.put(block.getPosition().getY(), block.getBlockTypeId()));
        return blocks;
    }

    private void save(String data, List<LayerBlock> blocks) {
        add(data, blocks).forEach((key, chunk) -> layerService.saveTerrainChunk(WORLD, data, key, chunk));
    }

    /** The stored chunks with additional blocks. */
    private Map<String, LayerChunkData> add(String data, List<LayerBlock> blocks) {
        Map<String, LayerChunkData> chunks = new HashMap<>();
        for (LayerBlock block : blocks) {
            Vector3Int position = block.getBlock().getPosition();
            chunks.computeIfAbsent(
                            chunkKey(position.getX(), position.getZ()),
                            key -> layerService
                                    .loadTerrainChunk(WORLD, data, key)
                                    .orElseGet(LayerChunkData::new))
                    .getBlocks()
                    .add(block);
        }
        return chunks;
    }

    private static String chunkKey(int x, int z) {
        return Math.floorDiv(x, CHUNK) + ":" + Math.floorDiv(z, CHUNK);
    }

    private static LayerBlock block(int x, int y, int z, String type) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(Vector3Int.builder().x(x).y(y).z(z).build())
                        .blockTypeId(type)
                        .build())
                .build();
    }
}
