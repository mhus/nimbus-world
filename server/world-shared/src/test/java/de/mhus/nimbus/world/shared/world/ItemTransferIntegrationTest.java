package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.generated.types.PlayerInfo;
import de.mhus.nimbus.generated.types.ShortcutDefinition;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterRepository;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.region.RItemService;
import de.mhus.nimbus.world.shared.region.RegionCharacterSettings;
import de.mhus.nimbus.world.shared.sector.RUserRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Proves against a real MongoDB that no item is doubled or lost when several requests change the same document. */
@DataMongoTest
@Testcontainers
@Import({ItemTransferIntegrationTest.TestConfig.class, WChestService.class, RCharacterService.class})
class ItemTransferIntegrationTest {

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = {WChestRepository.class, RCharacterRepository.class})
    static class TestConfig {}

    @Container
    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0").withExposedPorts(27017);

    @DynamicPropertySource
    static void setProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", mongoDBContainer::getReplicaSetUrl);
    }

    @MockitoBean
    private RItemService itemService;

    @MockitoBean
    private RUserRepository userRepository;

    @MockitoBean
    private RegionCharacterSettings characterSettings;

    @Autowired
    private WChestService chests;

    @Autowired
    private WChestRepository chestRepository;

    @Autowired
    private RCharacterService characters;

    @Autowired
    private RCharacterRepository characterRepository;

    @BeforeEach
    void setUp() {
        chestRepository.deleteAll();
        characterRepository.deleteAll();
    }

    @Test
    void aUniqueItemIsTakenOnce() throws Exception {
        String chest = chest(ref("sword~a", 1), ref("wood", 5));

        List<Boolean> taken =
                parallel(16, () -> chests.takeItem(chest, "sword~a", 1).isPresent());

        assertThat(taken).containsOnlyOnce(true);
        assertThat(items(chest)).containsExactly("wood=5");
    }

    @Test
    void aStackIsNeverOverdrawn() throws Exception {
        String chest = chest(ref("wood", 20));

        List<Boolean> taken =
                parallel(16, () -> chests.takeItem(chest, "wood", 3).isPresent());

        assertThat(taken).filteredOn(done -> done).hasSize(6);
        assertThat(items(chest)).containsExactly("wood=2");
    }

    @Test
    void nothingIsTakenIfThereIsNotEnough() {
        String chest = chest(ref("wood", 2));

        assertThat(chests.takeItem(chest, "wood", 3)).isEmpty();
        assertThat(chests.takeItem(chest, "stone", 1)).isEmpty();
        assertThat(chests.takeItem(chest, "wood", -1)).isEmpty();
        assertThat(items(chest)).containsExactly("wood=2");
    }

    @Test
    void oneOfSeveralEntriesOfAnItemIsTaken() {
        String chest = chest(ref("apple", 1), ref("apple", 4));

        assertThat(chests.takeItem(chest, "apple", 4)).map(ItemRef::getAmount).contains(4);
        assertThat(items(chest)).containsExactly("apple=1");
    }

    @Test
    void stacksGrowTogether() throws Exception {
        String chest = chest();

        List<Boolean> put = parallel(16, () -> chests.putItem(chest, ref("wood", 2)));

        assertThat(put).containsOnly(true);
        assertThat(items(chest)).containsExactly("wood=32");
        assertThat(chests.putItem(chest, ref("sword~a", 1))).isTrue();
        assertThat(chests.putItem(chest, ref("sword~a", 1))).isFalse();
    }

    @Test
    void anEditorRemovesAndChangesEntries() {
        String chest = chest(ref("wood", 2), ref("stone", 7));

        chests.updateItemAmount(chest, "wood", 9);

        assertThat(chests.removeItem(chest, "stone")).isTrue();
        assertThat(chests.removeItem(chest, "stone")).isFalse();
        assertThat(items(chest)).containsExactly("wood=9");
        assertThatThrownBy(() -> chests.updateItemAmount(chest, "stone", 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStaleCharacterIsNotSaved() {
        RCharacter stale = character();
        characters.addBackpackItem(stale.getId(), "sword~a", 1);

        stale.setSilver(99);
        assertThatThrownBy(() -> characters.updateCharater(stale))
                .isInstanceOf(OptimisticLockingFailureException.class);

        RCharacter fresh = characters.getCharacter(stale.getId()).orElseThrow();
        assertThat(fresh.getBackpack().getItemIds()).containsEntry("sword~a", 1);
        fresh.setSilver(99);
        characters.updateCharater(fresh);
        // the returned character can be saved again
        characters.updateCharater(fresh);
        assertThat(characters.getCharacter(stale.getId()))
                .map(RCharacter::getSilver)
                .contains(99L);
    }

    @Test
    void settingsDoNotTouchTheBackpack() {
        RCharacter stale = character();
        characters.addBackpackItem(stale.getId(), "sword~a", 1);

        characters.updateEditorShortcuts(
                stale.getId(),
                Map.of("key1", ShortcutDefinition.builder().itemId("wood").build()));
        characters.setSkill("u1", "r1", "hero", "mining", 3);
        characters.incrementSkill("u1", "r1", "hero", "mining", -5);

        RCharacter fresh = characters.getCharacter(stale.getId()).orElseThrow();
        assertThat(fresh.getBackpack().getItemIds()).containsEntry("sword~a", 1);
        assertThat(fresh.getPublicData().getTitle()).isEqualTo("Hero");
        assertThat(fresh.getPublicData().getEditorShortcuts()).containsKey("key1");
        assertThat(fresh.getSkills()).containsEntry("mining", 0);
    }

    @Test
    void twoItemsCannotBePutIntoTheSameEmptySlot() {
        RCharacter hero = character();
        characters.addBackpackItem(hero.getId(), "sword~a", 1);
        characters.addBackpackItem(hero.getId(), "axe~a", 1);
        Map<WEARABLE_SLOT, String> empty = new HashMap<>();
        empty.put(WEARABLE_SLOT.LEFT_HAND_1, null);
        empty.put(WEARABLE_SLOT.RIGHT_HAND_1, null);
        Set<WEARABLE_SLOT> released = Set.of(WEARABLE_SLOT.LEFT_HAND_1);

        assertThat(characters.equipItem(hero.getId(), "sword~a", WEARABLE_SLOT.LEFT_HAND_1, empty, released))
                .isTrue();
        assertThat(characters.equipItem(hero.getId(), "axe~a", WEARABLE_SLOT.LEFT_HAND_1, empty, released))
                .isFalse();

        PlayerBackpack backpack =
                characters.getCharacter(hero.getId()).orElseThrow().getBackpack();
        assertThat(backpack.getWearingItemIds()).isEqualTo(Map.of(WEARABLE_SLOT.LEFT_HAND_1, "sword~a"));
        assertThat(backpack.getItemIds()).isEqualTo(Map.of("axe~a", 1));
    }

    private RCharacter character() {
        RCharacter character = new RCharacter("u1", "r1", "hero");
        character.setPublicData(PlayerInfo.builder().title("Hero").build());
        character.setBackpack(new PlayerBackpack());
        character.touchCreate();
        return characterRepository.save(character);
    }

    private String chest(ItemRef... items) {
        return chestRepository
                .save(WChest.builder()
                        .worldId("r1:w1")
                        .name("chest")
                        .items(new ArrayList<>(List.of(items)))
                        .build())
                .getId();
    }

    private List<String> items(String chest) {
        return chestRepository.findById(chest).orElseThrow().getItems().stream()
                .map(item -> item.getItemId() + "=" + item.getAmount())
                .toList();
    }

    private static ItemRef ref(String itemId, int amount) {
        return ItemRef.builder().itemId(itemId).amount(amount).build();
    }

    private static List<Boolean> parallel(int times, Callable<Boolean> task) throws Exception {
        try (var executor = Executors.newFixedThreadPool(times)) {
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> result : executor.invokeAll(
                    IntStream.range(0, times).mapToObj(i -> task).toList())) {
                results.add(result.get());
            }
            return results;
        }
    }
}
