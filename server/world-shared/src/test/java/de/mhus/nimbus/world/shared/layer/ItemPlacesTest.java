package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.DropPlaceService.Location;
import de.mhus.nimbus.world.shared.layer.ItemEditService.ItemPlace;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.ItemPlacementService;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemPosition;
import de.mhus.nimbus.world.shared.world.WItemPositionService;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ItemPlacesTest {

    private static final String WORLD = "earth:town";
    private static final BlockPosition TABLE = new BlockPosition(1, 5, 3);
    private static final BlockPosition ON_TABLE = new BlockPosition(1, 6, 3);

    @Mock
    private ItemPlacementService placementService;

    @Mock
    private WItemPositionService positionService;

    @Mock
    private WItemService itemService;

    @Mock
    private VisibleBlockService blockService;

    private ItemEditService items;
    private DropPlaceService dropPlaces;

    @BeforeEach
    void setUp() {
        items = new ItemEditService(placementService, positionService, itemService, blockService);
        dropPlaces = new DropPlaceService(blockService);
        Place table = place(TABLE);
        lenient().when(blockService.find(any(), any(), any())).thenReturn(Optional.empty());
        lenient()
                .when(blockService.find(WORLD, ModelEditService.toVector(TABLE), null))
                .thenReturn(Optional.of(table));
        lenient()
                .when(blockService.require(WORLD, ModelEditService.toVector(TABLE), null))
                .thenReturn(table);
        lenient()
                .when(blockService.draft(any()))
                .thenAnswer(call -> call.<List<Change>>getArgument(0).stream()
                        .map(change -> new Place(
                                change.place().layer(),
                                null,
                                0,
                                true,
                                LayerBlock.builder().block(change.block()).build()))
                        .toList());
        lenient()
                .when(positionService.getItemAt(any(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(Optional.empty());
        WItem apple = WItem.builder()
                .name("apple")
                .enabled(true)
                .publicData(Item.builder().title("Apple").build())
                .build();
        lenient().when(itemService.findByItemId(any(), any())).thenReturn(Optional.empty());
        lenient()
                .when(itemService.findByItemId(any(), org.mockito.ArgumentMatchers.eq("apple")))
                .thenReturn(Optional.of(apple));
    }

    @Test
    void nothingIsPlacedIfOneItemDoesNotFit() {
        assertThatThrownBy(() -> items.place(
                        WORLD, List.of(new ItemPlace("apple", ON_TABLE), new ItemPlace("apple", TABLE)), false, null))
                .hasMessageContaining("Block table is at 1,5,3");
        assertThatThrownBy(() -> items.place(WORLD, List.of(new ItemPlace("pear", ON_TABLE)), false, null))
                .hasMessageContaining("Unknown item pear");
        assertThatThrownBy(() -> items.place(
                        WORLD, List.of(new ItemPlace("apple", ON_TABLE), new ItemPlace("apple", ON_TABLE)), true, null))
                .hasMessageContaining("a place holds one item");
        verify(placementService, never()).place(any(), any(), any(), anyInt());
    }

    @Test
    void anItemIsReplacedOnlyOnRequest() {
        when(positionService.getItemAt(any(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(Optional.of(WItemPosition.builder().itemId("sword").build()));

        assertThatThrownBy(() -> items.place(WORLD, List.of(new ItemPlace("apple", ON_TABLE)), false, null))
                .hasMessageContaining("Item sword lies at 1,6,3");
    }

    @Test
    void aDropPlaceWinsOverTheItemInTheHand() {
        assertThat(dropPlaces.set(
                        WORLD, List.of(TABLE), new DropPlaceService.Options(null, "food", null, Map.of()), null))
                .singleElement()
                .satisfies(place -> {
                    assertThat(place.item()).isEqualTo(ON_TABLE);
                    assertThat(place.serverInfo())
                            .containsExactlyInAnyOrderEntriesOf(Map.of(
                                    "action",
                                    "drop.item",
                                    "forceAction",
                                    "true",
                                    "location",
                                    "top",
                                    "category",
                                    "food"));
                });
    }

    @Test
    void aDropPlaceNeedsRoomForTheItem() {
        BlockPosition below = new BlockPosition(1, 4, 3);
        when(blockService.require(WORLD, ModelEditService.toVector(below), null))
                .thenReturn(place(below));

        assertThatThrownBy(() -> dropPlaces.set(
                        WORLD, List.of(below), new DropPlaceService.Options(Location.TOP, null, null, null), null))
                .hasMessageContaining("Block table is where the item would lie: 1,5,3");
    }

    private static Place place(BlockPosition position) {
        Vector3Int vector = ModelEditService.toVector(position);
        return new Place(
                WLayer.builder().name("structures").build(),
                null,
                0,
                false,
                LayerBlock.builder()
                        .block(Block.builder()
                                .blockTypeId("table")
                                .position(vector)
                                .build())
                        .build());
    }
}
