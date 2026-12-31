package de.mhus.nimbus.world.generator.flora;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.generator.flora.PlantPlacementService.Planting;
import de.mhus.nimbus.world.generator.modelbuilder.LeafModelPartBuilder;
import de.mhus.nimbus.world.generator.modelbuilder.LogModelPartBuilder;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderModel;
import de.mhus.nimbus.world.generator.modelbuilder.ModelBuilderService;
import de.mhus.nimbus.world.shared.layer.BlockGroupService;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.TerrainCommitService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WItemService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

/** The ground is at 60, with the sea above it for z below 0. Hex 0;0 is 80 blocks high, chunks have 16. */
@ExtendWith(MockitoExtension.class)
class PlantsTest {

    private static final String WORLD = "earth:town";
    private static final int SIZE = 16;
    private static final WLayer GROUND = WLayer.builder()
            .worldId(WORLD)
            .name("ground")
            .layerDataId("ground")
            .baseGround(true)
            .build();
    private static final WLayer FLORA =
            WLayer.builder().worldId(WORLD).name("flora").layerDataId("flora").build();

    @Mock
    private WWorldService worldService;

    @Mock
    private WHexGridService hexGridService;

    @Mock
    private WLayerService layerService;

    @Mock
    private WAnythingService anythingService;

    @Mock
    private WItemService itemService;

    @Mock
    private TerrainCommitService commitService;

    @Mock
    private GroundEditService groundService;

    @Mock
    private BlockGroupService groupService;

    @Captor
    private ArgumentCaptor<List<List<LayerBlock>>> placed;

    private final Map<String, LayerChunkData> flora = new HashMap<>();
    private FloraGeneratorService generator;
    private PlantPlacementService placement;
    private PlantCatalogService catalog;

    @BeforeEach
    void setUp() {
        catalog = new PlantCatalogService(anythingService, itemService);
        PlantBuilder builder = new PlantBuilder(new ModelBuilderService(
                List.of(new LogModelPartBuilder(), new LeafModelPartBuilder()), new ObjectMapper(), anythingService));
        generator =
                new FloraGeneratorService(worldService, hexGridService, catalog, layerService, builder, commitService);
        placement =
                new PlantPlacementService(catalog, builder, groupService, groundService, layerService, worldService);

        WorldInfo info = new WorldInfo();
        info.setChunkSize(SIZE);
        info.setHexGridSize(80);
        WWorld world = new WWorld();
        world.setWorldId(WORLD);
        world.setPublicData(info);
        world.setSeaLevel(62);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        WHexGrid hex = new WHexGrid();
        hex.setPublicData(HexGrid.builder()
                .position(HexVector2.builder().q(0).r(0).build())
                .build());
        // Dense, 10 means that something grows everywhere
        hex.setParameters(Map.of("gf_flora", "coast", "gf_density", "10"));
        lenient().when(hexGridService.findByWorldIdAndPosition(any(), any())).thenReturn(Optional.of(hex));
        lenient()
                .when(hexGridService.findByWorldIdAndPositions(any(), any(), anyInt()))
                .thenReturn(Map.of("0;0", hex));

        lenient().when(layerService.findByWorldIdAndName(WORLD, "flora")).thenReturn(Optional.of(FLORA));
        lenient().when(layerService.findByWorldIdAndName(WORLD, "ground")).thenReturn(Optional.of(GROUND));
        lenient()
                .when(groundService.requireGroundLayer(any(), eq("flora"), any()))
                .thenReturn(FLORA);
        lenient().when(groundService.requireGroundLayer(any(), isNull(), any())).thenReturn(GROUND);
        lenient()
                .when(layerService.loadTerrainChunk(any(), eq("ground"), anyString()))
                .thenAnswer(call -> Optional.of(ground(call.getArgument(2))));
        lenient()
                .when(layerService.loadTerrainChunk(any(), eq("flora"), anyString()))
                .thenAnswer(call -> Optional.ofNullable(flora.get(call.<String>getArgument(2))));
        lenient().when(commitService.commit(any(), any(), any())).thenAnswer(call -> {
            flora.putAll(
                    call.<Supplier<Map<String, LayerChunkData>>>getArgument(2).get());
            return new TerrainCommitService.CommitResult(1, 1);
        });

        FloraPlantDefinition bush =
                plant("bush").blocks(List.of("r:bush")).land(true).build();
        FloraPlantDefinition kelp =
                plant("kelp").blocks(List.of("r:kelp", "r:top")).sea(true).build();
        FloraPlantDefinition palm = plant("palm")
                .model("tree")
                .parameters(Map.of("log", "r:log", "leaves", "r:leaves"))
                .land(true)
                .weight(0)
                .build();
        lenient()
                .when(anythingService.findByWorldIdAndCollection(anyString(), eq("flora")))
                .thenReturn(List.of(
                        flora("coast", bush, kelp, palm),
                        flora(
                                "plains",
                                bush,
                                plant("palm")
                                        .blocks(List.of("r:other"))
                                        .land(true)
                                        .build())));
        lenient()
                .when(anythingService.findByWorldIdAndCollectionAndName(anyString(), eq("flora"), eq("coast")))
                .thenReturn(Optional.of(flora("coast", bush, kelp, palm)));
        ModelBuilderModel tree = ModelBuilderModel.builder()
                .steps(List.of(step("trunk"), step("crown")))
                .definitions(List.of(
                        definition("trunk", "log", Map.of("blockType", "$log", "heightFrom", 5, "heightTo", 5)),
                        definition("crown", "leaf", Map.of("blockType", "$leaves", "size", 2, "density", 1.0))))
                .build();
        lenient()
                .when(anythingService.findByWorldIdAndCollectionAndName(anyString(), eq("flora-models"), eq("tree")))
                .thenReturn(Optional.of(anything("tree", tree)));
    }

    @Test
    void generatesPlantsWhereTheyCanGrow() throws Exception {
        var result = generator.generateFlora(WORLD, 0, 0, FloraGeneratorService.Variation.NONE, false);

        assertThat(result.plants()).containsOnlyKeys("bush", "kelp");
        assertThat(blocks()).hasSize(result.placed());
        assertThat(blocks()).allSatisfy(block -> {
            boolean sea = block.getBlock().getPosition().getZ() < 0;
            assertThat(block.getBlock().getBlockTypeId()).isIn(sea ? List.of("r:kelp", "r:top") : List.of("r:bush"));
            assertThat(block.getBlock().getPosition().getY()).isBetween(61, 62);
        });
    }

    @Test
    void replacesOnlyTheGeneratedPlantsOfTheHex() throws Exception {
        store(block(0, 61, 5, "r:old", "gf_0_0_bush_99999"));
        store(block(1, 61, 5, "r:palm", "gp_0_0_palm_abc"), block(2, 61, 5, "r:hand", null));
        // Both are in chunks the hex shares with its neighbor
        store(block(36, 61, 5, "r:neighbor", "gf_1_0_bush_1"), block(30, 70, 5, "r:crown", "gf_1_0_tree_2"));

        generator.generateFlora(WORLD, 0, 0, FloraGeneratorService.Variation.NONE, false);

        assertThat(blocks())
                .extracting(block -> block.getBlock().getBlockTypeId())
                .contains("r:palm", "r:hand", "r:neighbor", "r:crown", "r:bush")
                .doesNotContain("r:old");
        assertThat(blocks()).extracting(block -> block.getBlock().getPosition()).doesNotHaveDuplicates();
    }

    @Test
    void anEpochCanHaveAnotherDensity() throws Exception {
        store(block(0, 61, 5, "r:old", "gf_0_0_bush_99999"), block(2, 61, 5, "r:hand", null));
        WLayer flora = layerService.findByWorldIdAndName(WORLD, "flora").orElseThrow();
        when(layerService.findByWorldIdAndName(WORLD, "flora", 1)).thenReturn(Optional.of(flora));

        var result = generator.generateFlora(WORLD, 0, 0, new FloraGeneratorService.Variation(1, "coast", 0.0), false);

        assertThat(result.flora()).isEqualTo("coast");
        assertThat(result.placed()).isZero();
        assertThat(blocks())
                .extracting(block -> block.getBlock().getBlockTypeId())
                .containsExactly("r:hand");
    }

    @Test
    void treesKeepTheirDistanceAndLeaveTheRestToOthers() throws Exception {
        when(anythingService.findByWorldIdAndCollectionAndName(anyString(), eq("flora"), eq("coast")))
                .thenReturn(Optional.of(flora(
                        "coast",
                        spaced("oak", 9.0),
                        // Seldom, otherwise birches can leave no room for a single oak
                        spaced("birch", 5.0).toBuilder().weight(0.2).build(),
                        plant("grass").blocks(List.of("r:grass")).land(true).build())));

        var result = generator.generateFlora(WORLD, 0, 0, FloraGeneratorService.Variation.NONE, false);

        assertThat(result.plants()).containsKeys("oak", "birch", "grass");
        List<LayerBlock> trees = blocks().stream()
                .filter(block -> !block.getBlock().getBlockTypeId().equals("r:grass"))
                .toList();
        for (LayerBlock first : trees) {
            for (LayerBlock second : trees) {
                if (first != second) {
                    assertThat(distance(first, second)).isGreaterThanOrEqualTo((spacing(first) + spacing(second)) / 2);
                }
            }
        }
    }

    private static FloraPlantDefinition spaced(String name, double spacing) {
        return plant(name)
                .blocks(List.of("r:" + name))
                .land(true)
                .spacing(spacing)
                .build();
    }

    private static double spacing(LayerBlock block) {
        return block.getBlock().getBlockTypeId().equals("r:oak") ? 9 : 5;
    }

    private static double distance(LayerBlock first, LayerBlock second) {
        Vector3Int from = first.getBlock().getPosition();
        Vector3Int to = second.getBlock().getPosition();
        return Math.hypot(from.getX() - to.getX(), from.getZ() - to.getZ());
    }

    @Test
    void placesATreeWithItsWholeTrunk() {
        placement.place(WORLD, null, List.of(new Planting(5, 5, "palm", "coast", null, null)), false);

        verify(groupService).add(eq(WORLD), eq("flora"), isNull(), placed.capture(), eq(false));
        List<LayerBlock> palm = placed.getValue().getFirst();
        assertThat(palm).extracting(LayerBlock::getGroup).allMatch(group -> group.startsWith("gp_0_0_palm_"));
        assertThat(palm.stream()
                        .filter(block -> block.getBlock().getBlockTypeId().equals("r:log"))
                        .map(block -> block.getBlock().getPosition().getY()))
                .containsExactlyInAnyOrder(61, 62, 63, 64, 65);
        assertThat(palm).extracting(block -> block.getBlock().getBlockTypeId()).contains("r:leaves");
    }

    @Test
    void floatingPlantsAreOnTheWaterAndOthersOnItsBottom() {
        FloraPlantDefinition lily =
                plant("lily").blocks(List.of("r:lily")).sea(true).floating(true).build();
        FloraPlantDefinition kelp =
                plant("kelp").blocks(List.of("r:kelp")).sea(true).build();
        when(anythingService.findByWorldIdAndCollection(anyString(), eq("flora")))
                .thenReturn(List.of(flora("pond", lily, kelp)));

        placement.place(
                WORLD,
                null,
                List.of(new Planting(5, -5, "lily", null, null, null), new Planting(6, -5, "kelp", null, null, null)),
                false);

        verify(groupService).add(any(), any(), any(), placed.capture(), anyBoolean());
        assertThat(placed.getValue())
                .extracting(plant -> plant.getFirst().getBlock().getPosition().getY())
                .containsExactly(63, 61);
        assertThat(catalog.findFloating(WORLD)).containsExactly("lily");
    }

    @Test
    void playersCanCollectWhatThePlantSays() {
        FloraPlantDefinition mushroom = plant("mushroom")
                .blocks(List.of("r:mushroom", "r:cap"))
                .land(true)
                .collect(new PlantCollect("100:mushroom:1", 60, null, null))
                .build();
        FloraPlantDefinition apples = plant("apples")
                .model("tree")
                .parameters(Map.of("log", "r:log", "leaves", "r:leaves"))
                .land(true)
                .collect(new PlantCollect("50:apple:2", null, null, List.of("r:leaves")))
                .build();
        when(anythingService.findByWorldIdAndCollection(anyString(), eq("flora")))
                .thenReturn(List.of(flora("wood", mushroom, apples)));

        placement.place(
                WORLD,
                null,
                List.of(
                        new Planting(5, 5, "mushroom", null, null, null),
                        new Planting(12, 5, "apples", null, null, null)),
                false);

        verify(groupService).add(any(), any(), any(), placed.capture(), anyBoolean());
        verify(itemService).requireExisting(any(), eq(Set.of("mushroom")));
        assertThat(placed.getValue().getFirst())
                .filteredOn(block -> block.getBlock().getMetadata() != null)
                .singleElement()
                .satisfies(block -> {
                    assertThat(block.getBlock().getBlockTypeId()).isEqualTo("r:mushroom");
                    assertThat(block.getGroup()).startsWith("gp_");
                    assertThat(block.getBlock().getMetadata().getInteractive()).isTrue();
                    assertThat(block.getBlock().getMetadata().getServer())
                            .isEqualTo(Map.of(
                                    "action", "collect", "collectReward", "100:mushroom:1", "collectCooldown", "60"));
                });
        assertThat(placed.getValue().get(1))
                .allSatisfy(block -> assertThat(block.getBlock().getMetadata() != null)
                        .isEqualTo(block.getBlock().getBlockTypeId().equals("r:leaves")));
    }

    @Test
    void refusesAPlantWithAWrongReward() {
        FloraPlantDefinition mushroom = plant("mushroom")
                .blocks(List.of("r:mushroom"))
                .land(true)
                .collect(new PlantCollect("mushroom", null, null, null))
                .build();
        when(anythingService.findByWorldIdAndCollectionAndName(anyString(), eq("flora"), eq("coast")))
                .thenReturn(Optional.of(flora("coast", mushroom)));

        assertThatThrownBy(() -> generator.generateFlora(WORLD, 0, 0, FloraGeneratorService.Variation.NONE, true))
                .hasMessageContaining("Plant mushroom: Reward has to be probability:item:quantity");
    }

    @Test
    void placesABlueprintWithOtherBlocks() {
        placement.place(
                WORLD,
                null,
                List.of(new Planting(5, 5, null, null, "tree", Map.of("log", "r:birch", "leaves", "r:red"))),
                true);

        verify(groupService).add(any(), any(), any(), placed.capture(), eq(true));
        assertThat(placed.getValue().getFirst())
                .extracting(block -> block.getBlock().getBlockTypeId())
                .containsOnly("r:birch", "r:red");
    }

    @Test
    void refusesPlacesWhereAPlantCanNotGrow() {
        assertFails("can not grow at 5,-5: it is SEA, 2 deep", new Planting(5, -5, "bush", null, null, null));
        assertFails("Unknown plant: rose", new Planting(5, 5, "rose", null, null, null));
        assertFails("either a plant or a blueprint", new Planting(5, 5, "bush", null, "tree", null));
        assertFails("Model not found", new Planting(5, 5, null, null, "typo", null));
        verify(groupService, never()).add(any(), any(), any(), any(), anyBoolean());
    }

    private void assertFails(String message, Planting planting) {
        assertThatThrownBy(() -> placement.place(
                        WORLD, null, List.of(new Planting(1, 1, "bush", null, null, null), planting), false))
                .hasMessageContaining(message);
    }

    @Test
    void listsPlantsThatLookTheSameOnce() {
        var plants = catalog.list(WORLD).plants();

        assertThat(plants)
                .extracting(PlantCatalogService.PlantInfo::name)
                .containsExactly("bush", "kelp", "palm", "palm");
        assertThat(plants.getFirst().flora()).containsExactly("coast", "plains");
        assertThat(plants.get(1).grows()).containsExactly(FloraCategory.SEA);
    }

    private List<LayerBlock> blocks() {
        return flora.values().stream()
                .flatMap(chunk -> chunk.getBlocks().stream())
                .toList();
    }

    private void store(LayerBlock... blocks) {
        for (LayerBlock block : blocks) {
            Vector3Int position = block.getBlock().getPosition();
            flora.computeIfAbsent(
                            Math.floorDiv(position.getX(), SIZE) + ":" + Math.floorDiv(position.getZ(), SIZE),
                            key -> new LayerChunkData())
                    .getBlocks()
                    .add(block);
        }
    }

    private static LayerChunkData ground(String key) {
        String[] chunk = key.split(":");
        List<LayerBlock> blocks = new ArrayList<>();
        for (int x = Integer.parseInt(chunk[0]) * SIZE; x < (Integer.parseInt(chunk[0]) + 1) * SIZE; x++) {
            for (int z = Integer.parseInt(chunk[1]) * SIZE; z < (Integer.parseInt(chunk[1]) + 1) * SIZE; z++) {
                blocks.add(block(x, 60, z, "n:sa", null));
                if (z < 0) {
                    blocks.add(block(x, 62, z, "n:o", null));
                }
            }
        }
        return LayerChunkData.builder().blocks(blocks).build();
    }

    private static LayerBlock block(int x, int y, int z, String type, String group) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(Vector3Int.builder().x(x).y(y).z(z).build())
                        .blockTypeId(type)
                        .build())
                .group(group)
                .build();
    }

    private static FloraPlantDefinition.FloraPlantDefinitionBuilder plant(String name) {
        return FloraPlantDefinition.builder().name(name);
    }

    private static WAnything flora(String name, FloraPlantDefinition... plants) {
        return anything(
                name, FloraTypeDefinition.builder().plants(List.of(plants)).build());
    }

    private static WAnything anything(String name, Object data) {
        return WAnything.builder().name(name).data(data).build();
    }

    private static ModelBuilderModel.Step step(String name) {
        return ModelBuilderModel.Step.builder().step(name).build();
    }

    private static ModelBuilderModel.StepDefinition definition(String name, String type, Map<String, Object> values) {
        return ModelBuilderModel.StepDefinition.builder()
                .name(name)
                .type(type)
                .parameters(values)
                .build();
    }
}
