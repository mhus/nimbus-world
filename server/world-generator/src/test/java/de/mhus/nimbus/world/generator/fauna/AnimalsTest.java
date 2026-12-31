package de.mhus.nimbus.world.generator.fauna;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.EntityModel;
import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.generator.fauna.AnimalPlacementService.Area;
import de.mhus.nimbus.world.generator.fauna.AnimalPlacementService.HerdInfo;
import de.mhus.nimbus.world.generator.fauna.AnimalPlacementService.Placement;
import de.mhus.nimbus.world.generator.fauna.FaunaGeneratorService.Variation;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.EntityChangePublisher;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WEntityModel;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import de.mhus.nimbus.world.shared.world.WEntityService;
import de.mhus.nimbus.world.shared.world.WEntityType;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WItemService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

/** The ground is at 60, from x = 20 on at 70, with 2 blocks of sea above it for z below 0 and 1 below -20. Chunks have 16 blocks. */
@ExtendWith(MockitoExtension.class)
class AnimalsTest {

    private static final String WORLD = "earth:town";
    private static final int SIZE = 16;
    private static final WLayer GROUND = WLayer.builder()
            .worldId(WORLD)
            .name("ground")
            .layerDataId("ground")
            .baseGround(true)
            .epoches(List.of(0, 2))
            .build();

    @Mock
    private WWorldService worldService;

    @Mock
    private WHexGridService hexGridService;

    @Mock
    private WLayerService layerService;

    @Mock
    private WAnythingService anythingService;

    @Mock
    private WEntityModelService modelService;

    @Mock
    private WItemService itemService;

    @Mock
    private WEntityService entityService;

    @Mock
    private GroundEditService groundService;

    @Mock
    private WorldRedisMessagingService messagingService;

    private final List<WEntity> entities = new ArrayList<>();
    private final WHexGrid hex = new WHexGrid();
    private FaunaGeneratorService generator;
    private AnimalPlacementService placement;
    private AnimalCatalogService catalog;

    @BeforeEach
    void setUp() {
        catalog = new AnimalCatalogService(anythingService, modelService, itemService);
        FaunaNameService names = new FaunaNameService();
        names.init();
        AnimalFactory factory = new AnimalFactory(names);
        AnimalStore store =
                new AnimalStore(entityService, new EntityChangePublisher(messagingService, new ObjectMapper()));
        generator = new FaunaGeneratorService(worldService, hexGridService, layerService, catalog, factory, store);
        placement = new AnimalPlacementService(catalog, factory, store, groundService, layerService, worldService);

        WorldInfo info = new WorldInfo();
        info.setChunkSize(SIZE);
        info.setHexGridSize(80);
        WWorld world = new WWorld();
        world.setWorldId(WORLD);
        world.setPublicData(info);
        world.setSeaLevel(62);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        hex.setPublicData(HexGrid.builder()
                .position(HexVector2.builder().q(0).r(0).build())
                .build());
        hex.setParameters(Map.of("gf_fauna", "coast"));
        lenient()
                .when(hexGridService.findByWorldIdAndPositions(any(), any(), anyInt()))
                .thenReturn(Map.of("0;0", hex));
        lenient().when(layerService.findByWorldIdAndName(WORLD, "ground")).thenReturn(Optional.of(GROUND));
        lenient()
                .when(layerService.findByWorldIdAndName(eq(WORLD), eq("ground"), anyInt()))
                .thenReturn(Optional.of(GROUND));
        lenient().when(groundService.requireGroundLayer(any(), any(), any())).thenReturn(GROUND);
        lenient()
                .when(layerService.loadTerrainChunk(any(), eq("ground"), anyString()))
                .thenAnswer(call -> Optional.of(ground(call.getArgument(2))));

        WAnything coast = anything(
                "coast",
                FaunaTypeDefinition.builder()
                        .animals(List.of(
                                FaunaAnimalDefinition.builder()
                                        .name("deer")
                                        .model("deer")
                                        .amountMin(10)
                                        .amountMax(10)
                                        .groupsMin(2)
                                        .groupsMax(2)
                                        .land(true)
                                        .radius(40)
                                        .behaviorModel("PreyAnimalBehavior")
                                        .build(),
                                FaunaAnimalDefinition.builder()
                                        .name("fish_school")
                                        .model("fish")
                                        .amountMin(4)
                                        .amountMax(4)
                                        .collect(new AnimalCollect("100:scale:1", 30, "100:fish:1"))
                                        .sea(true)
                                        .build(),
                                FaunaAnimalDefinition.builder()
                                        .name("bear")
                                        .model("bear")
                                        .land(true)
                                        .when("landCount < 0")
                                        .build()))
                        .build());
        lenient()
                .when(anythingService.findByWorldIdAndCollection(anyString(), eq("fauna")))
                .thenReturn(List.of(coast));
        lenient()
                .when(anythingService.findByWorldIdAndCollectionAndName(anyString(), eq("fauna"), eq("coast")))
                .thenReturn(Optional.of(coast));
        lenient()
                .when(modelService.findByModelId(any(), eq("husky")))
                .thenReturn(Optional.of(WEntityModel.builder()
                        .name("husky")
                        .publicData(EntityModel.builder().type("animal").build())
                        .build()));

        lenient().when(entityService.saveAll(any())).thenAnswer(call -> {
            for (WEntity entity : call.<List<WEntity>>getArgument(0)) {
                entities.removeIf(other -> other.getName().equals(entity.getName()));
                entities.add(entity);
            }
            return call.getArgument(0);
        });
        lenient()
                .doAnswer(call -> {
                    List<String> gone = call.<Collection<WEntity>>getArgument(0).stream()
                            .map(WEntity::getName)
                            .toList();
                    return entities.removeIf(entity -> gone.contains(entity.getName()));
                })
                .when(entityService)
                .deleteAll(any());
        lenient()
                .when(entityService.findByNamePrefix(any(), anyString()))
                .thenAnswer(call -> entities.stream()
                        .filter(entity -> entity.getName().startsWith(call.getArgument(1)))
                        .map(AnimalsTest::copy)
                        .toList());
        lenient()
                .when(entityService.findBySourceAndChunks(any(), anyString(), any()))
                .thenAnswer(call -> entities.stream()
                        .filter(entity -> call.getArgument(1).equals(entity.getSource()))
                        .map(AnimalsTest::copy)
                        .toList());
    }

    @Test
    void playersCanCollectFromAnimals() {
        generator.generateFauna(WORLD, 0, 0, Variation.NONE, false);

        verify(itemService).requireExisting(any(), eq(Set.of("scale", "fish")));
        assertThat(entities)
                .filteredOn(animal -> animal.getModelId().equals("fish"))
                .allSatisfy(animal -> assertThat(animal.getServer())
                        .containsEntry("action", "collect")
                        .containsEntry("collectReward", "100:scale:1")
                        .containsEntry("collectCooldown", "30")
                        .containsEntry("lootReward", "100:fish:1"));
        assertThat(entities)
                .filteredOn(animal -> animal.getModelId().equals("deer"))
                .allSatisfy(animal -> assertThat(animal.getServer()).containsOnlyKeys("roam_radius"));
    }

    @Test
    void generatesHerdsThatAreVisibleAndStandNextToEachOther() {
        assertThat(generator.generateFauna(WORLD, 0, 0, Variation.NONE, true).created())
                .isEqualTo(14);
        assertThat(entities).isEmpty();

        var result = generator.generateFauna(WORLD, 0, 0, Variation.NONE, false);

        assertThat(result.animals()).isEqualTo(Map.of("deer", 10, "fish_school", 4));
        assertThat(result.removed()).isZero();
        assertThat(entities).hasSize(14).allSatisfy(animal -> {
            assertThat(animal.getEpoches()).containsExactly(0, 2);
            assertThat(animal.getSource()).isEqualTo("fauna-generator");
            assertThat(animal.getType()).isEqualTo(WEntityType.ANIMAL);
            boolean sea = animal.getPosition().getZ() < 0;
            assertThat(animal.getModelId()).isEqualTo(sea ? "fish" : "deer");
            double ground = animal.getPosition().getX() < 20 ? 61 : 71;
            assertThat(animal.getPosition().getY()).isEqualTo(sea ? 62 : ground);
            assertThat(distance(animal)).isLessThan(8);
        });
        // Two herds may meet at the same place
        assertThat(entities.stream()
                        .collect(
                                Collectors.groupingBy(animal -> StringUtils.substringBeforeLast(animal.getName(), "_")))
                        .values())
                .allSatisfy(herd ->
                        assertThat(herd).extracting(WEntity::getPosition).doesNotHaveDuplicates());
        verify(messagingService).publish(eq(WORLD), eq("entities.changed"), contains("gf_0_0_deer_0_"));
    }

    @Test
    void replacesOnlyTheGeneratedAnimalsOfTheHex() {
        store("gf_0_0_deer_0_old", "fauna-generator");
        store("gf_1_0_deer_0_neighbor", "fauna-generator");
        store("gp_0_0_deer_abc_placed", "fauna-placed");
        store("gf_0_0_deer_0_foreign", "npc-generator");

        var result = generator.generateFauna(WORLD, 0, 0, Variation.NONE, false);

        assertThat(result.removed()).isEqualTo(1);
        assertThat(entities)
                .hasSize(17)
                .extracting(WEntity::getName)
                .contains("gf_1_0_deer_0_neighbor", "gp_0_0_deer_abc_placed", "gf_0_0_deer_0_foreign")
                .doesNotContain("gf_0_0_deer_0_old");
        // Those that are gone have to disappear as well
        verify(messagingService).publish(any(), any(), contains("gf_0_0_deer_0_old"));
    }

    @Test
    void laterEpochGetsItsOwnAnimalsAndTheEarlierOneKeepsThem() {
        generator.generateFauna(WORLD, 0, 0, Variation.NONE, false);
        List<String> before = entities.stream().map(WEntity::getName).toList();

        var result = generator.generateFauna(WORLD, 0, 0, new Variation(2, null), false);

        assertThat(result.epoches()).containsExactly(2);
        assertThat(result.removed()).isEqualTo(14);
        Map<List<Integer>, List<WEntity>> byEpoches =
                entities.stream().collect(Collectors.groupingBy(WEntity::getEpoches));
        assertThat(byEpoches).containsOnlyKeys(List.of(0), List.of(2));
        assertThat(byEpoches.get(List.of(0))).extracting(WEntity::getName).containsExactlyInAnyOrderElementsOf(before);
        assertThat(byEpoches.get(List.of(2))).hasSize(14);
        // A herd belongs to one of them only
        assertThat(byEpoches.get(List.of(2)))
                .extracting(animal -> AnimalNames.groupOf(animal.getName()))
                .doesNotContainAnyElementsOf(
                        before.stream().map(AnimalNames::groupOf).toList());

        // Once they are separate, a new generation replaces only those of the epoch
        generator.generateFauna(WORLD, 0, 0, new Variation(2, null), false);
        assertThat(entities).hasSize(28).extracting(WEntity::getName).containsAll(before);
    }

    @Test
    void leavesEpochsWithAnotherHexAlone() {
        hex.setEpoches(List.of(0, 1));

        assertThat(generator.generateFauna(WORLD, 0, 0, Variation.NONE, true).epoches())
                .containsExactly(0);
        assertThatThrownBy(() -> generator.generateFauna(WORLD, 0, 0, new Variation(0, "moon"), true))
                .hasMessageContaining("Unknown fauna: moon");
    }

    @Test
    void placesMovesAndRemovesAHerd() {
        HerdInfo herd = placement
                .place(WORLD, null, List.of(new Placement(5, 5, "deer", null, null, 3, 12.0, null)), false)
                .herds()
                .getFirst();
        assertThat(herd.group()).startsWith("gp_0_0_deer_");
        assertThat(herd.generated()).isFalse();
        assertThat(entities).hasSize(3).allSatisfy(animal -> {
            assertThat(animal.getServer()).containsEntry("roam_radius", "12.0");
            assertThat(animal.getMiddlePoint().getX()).isEqualTo(5.5);
        });

        placement.move(WORLD, null, List.of(herd.group()), 30, 2, true);
        assertThat(placement.find(WORLD, new Area(0, 0, 16, 16)))
                .singleElement()
                .isEqualTo(herd);
        placement.move(WORLD, null, List.of(herd.group()), 30, 2, false);
        assertThat(entities).allSatisfy(animal -> {
            assertThat(animal.getMiddlePoint().getX()).isEqualTo(35.5);
            assertThat(animal.getMiddlePoint().getZ()).isEqualTo(7.5);
            assertThat(animal.getPosition().getY()).isEqualTo(71);
        });
        assertThat(placement.find(WORLD, new Area(0, 0, 16, 16))).isEmpty();

        String one = herd.animals().getFirst().name();
        assertThat(placement.remove(WORLD, null, List.of(one), false).animals()).isEqualTo(1);
        assertThat(placement.remove(WORLD, null, List.of(herd.group()), false).animals())
                .isEqualTo(2);
        assertThat(entities).isEmpty();
    }

    @Test
    void animalsComeAndGoWithTheEpochs() {
        HerdInfo late = placement
                .place(WORLD, 2, List.of(new Placement(5, 5, "deer", null, null, 2, null, null)), false)
                .herds()
                .getFirst();
        assertThat(late.epoches()).containsExactly(2);

        HerdInfo herd = placement
                .place(WORLD, 0, List.of(new Placement(5, 5, "deer", null, null, 2, null, null)), false)
                .herds()
                .getFirst();
        assertThat(herd.epoches()).containsExactly(0, 2);

        String one = herd.animals().getFirst().name();
        assertThat(placement
                        .remove(WORLD, 1, List.of(one), true)
                        .herds()
                        .getFirst()
                        .epoches())
                .containsExactly(0);
        assertThat(entities)
                .filteredOn(animal -> animal.getName().equals(one))
                .singleElement()
                .satisfies(animal -> assertThat(animal.getEpoches()).containsExactly(0, 2));
        placement.remove(WORLD, 1, List.of(one), false);
        assertThat(entities).hasSize(4);
        assertThat(placement.find(WORLD, new Area(0, 0, 16, 16)))
                .filteredOn(found -> found.group().equals(herd.group()))
                .singleElement()
                .satisfies(found -> {
                    assertThat(found.epoches()).containsExactly(0, 2);
                    assertThat(found.animals())
                            .extracting(AnimalPlacementService.Member::epoches)
                            .containsExactly(List.of(0), null);
                });
        assertThatThrownBy(() -> placement.remove(WORLD, 1, List.of(one), false))
                .hasMessageContaining("epoch 1 or later");

        placement.remove(WORLD, 0, List.of(herd.group()), false);
        assertThat(entities)
                .hasSize(2)
                .allSatisfy(animal -> assertThat(animal.getName()).startsWith(late.group()));
    }

    @Test
    void placesAModelThatBelongsToNoFauna() {
        placement.place(WORLD, null, List.of(new Placement(5, 5, null, null, "husky", 1, null, "Bello")), false);

        assertThat(entities).singleElement().satisfies(animal -> {
            assertThat(animal.getModelId()).isEqualTo("husky");
            assertThat(animal.getBehaviorModel()).isEqualTo("PreyAnimalBehavior");
            assertThat(animal.getPublicData().getTitle()).isEqualTo("Bello");
        });
    }

    @Test
    void refusesWhatCanNotLiveThere() {
        assertFails("deer can not live at 5,-5: it is SEA", new Placement(5, -5, "deer", null, null, 1, null, null));
        assertFails("SEA, 1 deep", new Placement(5, -25, "fish_school", null, null, 1, null, null));
        assertFails("Unknown animal: unicorn", new Placement(5, 5, "unicorn", null, null, 1, null, null));
        assertFails("Unknown model", new Placement(5, 5, null, null, "farmer", 1, null, null));
        assertFails("either an animal or a model", new Placement(5, 5, "deer", null, "husky", 1, null, null));
        assertFails("1 to 100", new Placement(5, 5, "deer", null, null, 100, null, null));
        verify(entityService, never()).saveAll(any());

        store("farmer_1", "npc-generator");
        assertThatThrownBy(() -> placement.remove(WORLD, null, List.of("farmer_1"), false))
                .hasMessageContaining("not found");
    }

    @Test
    void listsWhereAnimalsLive() {
        assertThat(catalog.list(WORLD).animals())
                .extracting(AnimalCatalogService.AnimalInfo::lives)
                .containsExactly(List.of(FaunaCategory.LAND), List.of(FaunaCategory.SEA), List.of(FaunaCategory.LAND));
    }

    private void assertFails(String message, Placement animal) {
        assertThatThrownBy(() -> placement.place(
                        WORLD, null, List.of(new Placement(1, 1, "deer", null, null, 1, null, null), animal), false))
                .hasMessageContaining(message);
    }

    /** Like the database, changes of a loaded entity are only kept if it is saved. */
    private static WEntity copy(WEntity entity) {
        return new ObjectMapper().convertValue(entity, WEntity.class);
    }

    private void store(String name, String source) {
        entities.add(WEntity.builder().worldId(WORLD).name(name).source(source).build());
    }

    private static double distance(WEntity animal) {
        return Math.hypot(
                animal.getPosition().getX() - animal.getMiddlePoint().getX(),
                animal.getPosition().getZ() - animal.getMiddlePoint().getZ());
    }

    private static WAnything anything(String name, Object data) {
        return WAnything.builder().name(name).data(data).build();
    }

    private static LayerChunkData ground(String key) {
        String[] chunk = key.split(":");
        List<LayerBlock> blocks = new ArrayList<>();
        for (int x = Integer.parseInt(chunk[0]) * SIZE; x < (Integer.parseInt(chunk[0]) + 1) * SIZE; x++) {
            for (int z = Integer.parseInt(chunk[1]) * SIZE; z < (Integer.parseInt(chunk[1]) + 1) * SIZE; z++) {
                int height = x < 20 ? 60 : 70;
                // Shallow in the south
                int ground = z < -20 ? height + 1 : height;
                blocks.add(block(x, ground, z, "grass"));
                if (z < 0) {
                    blocks.add(block(x, height + 2, z, "n:o"));
                }
            }
        }
        return LayerChunkData.builder().blocks(blocks).build();
    }

    private static LayerBlock block(int x, int y, int z, String type) {
        return LayerBlock.builder()
                .block(de.mhus.nimbus.generated.types.Block.builder()
                        .position(Vector3Int.builder().x(x).y(y).z(z).build())
                        .blockTypeId(type)
                        .build())
                .build();
    }
}
