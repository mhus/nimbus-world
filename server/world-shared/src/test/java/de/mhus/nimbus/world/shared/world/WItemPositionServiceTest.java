package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

@ExtendWith(MockitoExtension.class)
class WItemPositionServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("earth:town");
    private static final WorldId PLAYER = WorldId.unchecked("earth:town::abc");
    private static final WorldId EDITOR = WorldId.unchecked("earth:town::e-0");

    @Mock
    private WItemPositionRepository repository;

    @Mock
    private RItemService itemService;

    @Mock
    private WWorldService worldService;

    @Mock
    private MongoTemplate mongoTemplate;

    private final List<WItemPosition> stored = new ArrayList<>();
    private WItemPositionService service;

    @BeforeEach
    void setUp() {
        service = new WItemPositionService(repository, itemService, worldService, mongoTemplate);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        WWorld world = new WWorld();
        world.setPublicData(info);
        lenient().when(worldService.getByWorldId(anyString())).thenReturn(Optional.of(world));
        lenient().when(repository.save(any())).thenAnswer(call -> {
            WItemPosition item = call.getArgument(0);
            if (stored.stream().noneMatch(other -> other == item)) {
                stored.add(item);
            }
            return item;
        });
        lenient()
                .doAnswer(call -> stored.removeIf(item -> item == call.getArgument(0)))
                .when(repository)
                .delete(any());
        lenient()
                .when(repository.findByWorldIdAndChunk(anyString(), anyString()))
                .thenAnswer(call -> find(call.getArgument(0), call.getArgument(1), null));
        lenient()
                .when(repository.findByWorldIdAndChunkAndEnabledAndEpochesContaining(
                        anyString(), anyString(), eq(true), anyInt()))
                .thenAnswer(call -> find(call.getArgument(0), call.getArgument(1), call.getArgument(3)));
    }

    @Test
    void theSameItemLiesAtSeveralPlaces() {
        put(WORLD, "apple", 1, 0);
        put(WORLD, "apple", 2, 0);

        assertThat(itemAt(WORLD, 1, 0)).contains("apple");
        assertThat(itemAt(WORLD, 2, 0)).contains("apple");

        remove(WORLD, 1, 0);

        assertThat(itemAt(WORLD, 1, 0)).isEmpty();
        assertThat(itemAt(WORLD, 2, 0)).contains("apple");
    }

    @Test
    void aPlaceHoldsOneItem() {
        put(WORLD, "apple", 1, 0);
        put(WORLD, "sword", 1, 0);

        assertThat(service.getItemsInChunk(WORLD, 0, 0, 0))
                .extracting(ItemBlockRef::getName)
                .containsExactly("sword");
    }

    @Test
    void otherEpochesKeepTheirItem() {
        put(WORLD, "apple", 1, 0);
        stored.getFirst().setEpoches(new ArrayList<>(List.of(0, 1)));

        put(WORLD, "sword", 1, 1);

        assertThat(itemAt(WORLD, 1, 0)).contains("apple");
        assertThat(itemAt(WORLD, 1, 1)).contains("sword");
    }

    @Test
    void playersTakeAnItemInTheirInstanceOnly() {
        put(WORLD, "apple", 1, 0);

        assertThat(remove(PLAYER, 1, 0)).contains("apple");

        assertThat(itemAt(PLAYER, 1, 0)).isEmpty();
        assertThat(service.getItemsInChunk(PLAYER, 0, 0, 0)).isEmpty();
        assertThat(itemAt(WORLD, 1, 0)).contains("apple");
        assertThat(remove(PLAYER, 1, 0)).isEmpty();
    }

    @Test
    void playersDropAnItemWhereTheyTookAnother() {
        put(WORLD, "apple", 1, 0);
        remove(PLAYER, 1, 0);

        put(PLAYER, "sword", 1, 0);
        assertThat(itemAt(PLAYER, 1, 0)).contains("sword");

        remove(PLAYER, 1, 0);
        assertThat(service.getItemsInChunk(PLAYER, 0, 0, 0)).isEmpty();
    }

    @Test
    void whatAPlayerDroppedAndTookIsGone() {
        put(PLAYER, "sword", 1, 0);
        remove(PLAYER, 1, 0);

        assertThat(service.getItemsInChunk(PLAYER, 0, 0, 0)).isEmpty();
        assertThat(stored).isEmpty();
    }

    @Test
    void editorsChangeTheWorld() {
        put(EDITOR, "apple", 1, 0);

        assertThat(stored).singleElement().extracting(WItemPosition::getWorldId).isEqualTo("earth:town");
        assertThat(itemAt(PLAYER, 1, 0)).contains("apple");
    }

    @Test
    void theItemLiesInTheBlockOfItsPosition() {
        WItemPosition placed = service.put(
                WORLD,
                ItemBlockRef.builder()
                        .name("apple")
                        .position(Vector3.builder().x(-0.4).y(5.9).z(3.2).build())
                        .build(),
                0);

        assertThat(placed.getChunk()).isEqualTo("-1:0");
        assertThat(service.getItemAt(WORLD, -1, 5, 3, 0)).isPresent();
    }

    private void put(WorldId world, String name, int x, int epoch) {
        service.put(
                world,
                ItemBlockRef.builder()
                        .name(name)
                        .position(Vector3.builder().x(x).y(5).z(3).build())
                        .build(),
                epoch);
    }

    private Optional<String> remove(WorldId world, int x, int epoch) {
        return service.remove(world, Vector3Int.builder().x(x).y(5).z(3).build(), epoch)
                .map(WItemPosition::getItemId);
    }

    private Optional<String> itemAt(WorldId world, int x, int epoch) {
        return service.getItemAt(world, x, 5, 3, epoch).map(WItemPosition::getItemId);
    }

    private List<WItemPosition> find(String worldId, String chunk, Integer epoch) {
        return stored.stream()
                .filter(item -> item.getWorldId().equals(worldId)
                        && item.getChunk().equals(chunk)
                        && (epoch == null
                                || item.isEnabled() && item.getEpoches().contains(epoch)))
                .toList();
    }
}
