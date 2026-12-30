package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.layer.BlockGroupService.Area;
import de.mhus.nimbus.world.shared.layer.BlockGroupService.GroupRef;
import de.mhus.nimbus.world.shared.layer.BlockGroupService.Offset;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Chunks of 16 x 16 columns, the ground climbs from 60 to 65 at x = 20. */
@ExtendWith(MockitoExtension.class)
class BlockGroupServiceTest {

    private static final String WORLD = "earth:town";
    private static final int SIZE = 16;

    @Mock
    private WLayerService layerService;

    @Mock
    private WWorldService worldService;

    @Mock
    private EditDraftService draftService;

    @Mock
    private GroundEditService groundService;

    @Mock
    private WBlockTypeService blockTypeService;

    private final Map<Vector3Int, LayerBlock> drafts = new HashMap<>();
    private final Map<String, LayerChunkData> flora = new HashMap<>();
    private BlockGroupService service;

    @BeforeEach
    void setUp() {
        service = new BlockGroupService(layerService, worldService, draftService, groundService, blockTypeService);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(SIZE);
        WWorld world = new WWorld();
        world.setPublicData(info);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        lenient()
                .when(groundService.requireGroundLayer(any(), eq("flora"), any()))
                .thenReturn(layer("flora", false));
        lenient().when(groundService.requireGroundLayer(any(), isNull(), any())).thenReturn(layer("ground", true));
        lenient()
                .when(groundService.requireGroundLayer(any(), eq("ground"), any()))
                .thenReturn(layer("ground", true));
        lenient().when(blockTypeService.findByBlockId(any(), anyString())).thenReturn(Optional.of(new WBlockType()));
        lenient().when(blockTypeService.findByBlockId(any(), eq("$log"))).thenReturn(Optional.empty());
        lenient().when(draftService.findBlocks(any(), anyInt(), eq(""))).thenReturn(drafts);
        lenient()
                .doAnswer(call -> {
                    call.<Collection<LayerBlock>>getArgument(3)
                            .forEach(block -> drafts.put(block.getBlock().getPosition(), block));
                    return null;
                })
                .when(draftService)
                .write(any(), anyInt(), isNull(), any());
        lenient()
                .when(layerService.loadTerrainChunk(any(), eq("flora"), any()))
                .thenAnswer(call -> Optional.ofNullable(flora.get(call.<String>getArgument(2))));
        lenient()
                .when(layerService.loadTerrainChunk(any(), eq("ground"), any()))
                .thenAnswer(call -> Optional.of(ground(call.getArgument(2))));
        lenient()
                .doAnswer(call -> drafts.keySet().removeAll(call.<Set<Vector3Int>>getArgument(3)))
                .when(draftService)
                .withdraw(any(), anyInt(), isNull(), any());
        // The crown reaches into the next chunk
        store(block(14, 61, 5, "log", "tree"), block(14, 62, 5, "log", "tree"));
        store(block(15, 63, 5, "leaves", "tree"), block(16, 63, 5, "leaves", "tree"));
        store(block(3, 61, 3, "bush", "bush"), block(4, 61, 3, "bush", null));
    }

    @Test
    void findsWholeGroupsInTheArea() {
        var found = service.find(WORLD, "flora", null, new Area(16, 0, 4, 16));

        assertThat(found).hasSize(1);
        assertThat(found.getFirst())
                .returns("tree", BlockGroupService.GroupInfo::group)
                .returns(4, BlockGroupService.GroupInfo::blocks)
                .returns(new ModelEditService.BlockPosition(14, 61, 5), BlockGroupService.GroupInfo::foot)
                .returns(new ModelEditService.Bounds(14, 61, 5, 16, 63, 5), BlockGroupService.GroupInfo::bounds)
                .returns(Map.of("log", 2, "leaves", 2), BlockGroupService.GroupInfo::blockTypes);
        assertThatThrownBy(() -> service.find(WORLD, "flora", null, new Area(0, 0, 500, 1)))
                .hasMessageContaining("1 to 128");
    }

    @Test
    void movesAGroupToTheHeightOfTheNewPlace() {
        var tree = List.of(new GroupRef("tree", 16, 5));

        service.move(WORLD, "flora", null, tree, new Offset(7, null, 1), true);
        assertThat(drafts).isEmpty();
        var result = service.move(WORLD, "flora", null, tree, new Offset(7, null, 1), false);

        assertThat(result.covered()).isZero();
        assertThat(result.groups().getFirst().bounds()).isEqualTo(new ModelEditService.Bounds(21, 66, 6, 23, 68, 6));
        // Works with the drafted blocks from now on
        service.move(WORLD, "flora", null, List.of(new GroupRef("tree", 21, 6)), new Offset(0, 2, 0), false);
        var moved = service.find(WORLD, "flora", null, new Area(0, 0, 40, 16));
        assertThat(moved).hasSize(2);
        assertThat(moved.getLast().bounds()).isEqualTo(new ModelEditService.Bounds(21, 68, 6, 23, 70, 6));
        assertThat(moved.getLast().blocks()).isEqualTo(4);
    }

    @Test
    void movesByLessThanTheSizeOfTheGroup() {
        service.move(WORLD, "flora", null, List.of(new GroupRef("tree", 14, 5)), new Offset(1, 0, 0), false);

        var moved = service.find(WORLD, "flora", null, new Area(14, 5, 4, 1));
        assertThat(moved.getFirst().bounds()).isEqualTo(new ModelEditService.Bounds(15, 61, 5, 17, 63, 5));
        assertThat(moved.getFirst().blocks()).isEqualTo(4);
    }

    @Test
    void doesNotReplaceOtherBlocks() {
        store(block(16, 62, 6, "stone", null));

        var result =
                service.move(WORLD, "flora", null, List.of(new GroupRef("tree", 14, 5)), new Offset(2, 0, 1), false);

        assertThat(result.covered()).isEqualTo(1);
        assertThat(result.groups().getFirst().blocks()).isEqualTo(3);
        assertThat(drafts).doesNotContainKey(vector(16, 62, 6));
        assertThatThrownBy(() -> service.move(
                        WORLD, "flora", null, List.of(new GroupRef("bush", 3, 3)), new Offset(1, 0, 0), false))
                .hasMessageContaining("something else at 4,61,3");
    }

    @Test
    void removesGroupsOnly() {
        service.remove(WORLD, "flora", null, List.of(new GroupRef("bush", 3, 3), new GroupRef("tree", 14, 5)), false);

        assertThat(drafts).hasSize(5);
        assertThat(service.find(WORLD, "flora", null, new Area(0, 0, 40, 16))).isEmpty();
        assertThatThrownBy(() -> service.remove(WORLD, "flora", null, List.of(new GroupRef("bush", 3, 3)), false))
                .hasMessageContaining("Group bush is not in the chunk");
    }

    @Test
    void leavesNothingBehindOfAGroupThatWasOnlyDrafted() {
        service.add(WORLD, "flora", null, List.of(List.of(block(8, 61, 8, "log", "palm"))), false);
        service.move(WORLD, "flora", null, List.of(new GroupRef("palm", 8, 8)), new Offset(1, 0, 0), false);
        assertThat(drafts).containsOnlyKeys(vector(9, 61, 8));

        service.remove(WORLD, "flora", null, List.of(new GroupRef("palm", 9, 8)), false);

        assertThat(drafts).isEmpty();
    }

    @Test
    void commitsOnlyTheDraftsOfAGroupWithThePlacesItHasLeft() {
        service.add(WORLD, "flora", null, List.of(List.of(block(8, 61, 8, "log", "palm"))), false);
        service.move(WORLD, "flora", null, List.of(new GroupRef("tree", 14, 5)), new Offset(60, 0, 0), false);

        var result = service.commit(WORLD, "flora", null, List.of("tree"));

        assertThat(result.blocks()).isEqualTo(4);
        assertThat(result.removed()).isEqualTo(4);
        verify(draftService)
                .commit(
                        any(),
                        eq(0),
                        isNull(),
                        eq(Set.of(
                                vector(14, 61, 5),
                                vector(14, 62, 5),
                                vector(15, 63, 5),
                                vector(16, 63, 5),
                                vector(74, 61, 5),
                                vector(74, 62, 5),
                                vector(75, 63, 5),
                                vector(76, 63, 5))));
        assertThatThrownBy(() -> service.commit(WORLD, "flora", null, List.of("bush")))
                .hasMessageContaining("No uncommitted blocks of [bush]");
    }

    @Test
    void commitsGroupsThatReplaceEachOtherOnlyTogether() {
        service.remove(WORLD, "flora", null, List.of(new GroupRef("bush", 3, 3)), false);
        service.add(WORLD, "flora", null, List.of(List.of(block(3, 61, 3, "log", "palm"))), false);

        assertThatThrownBy(() -> service.commit(WORLD, "flora", null, List.of("palm")))
                .hasMessageContaining("also needed: [bush]");
        assertThat(service.commit(WORLD, "flora", null, List.of("palm", "bush")).blocks())
                .isEqualTo(1);
    }

    @Test
    void refusesTheGroundAndUnknownBlocks() {
        assertThatThrownBy(() -> service.remove(WORLD, "ground", null, List.of(new GroupRef("road", 0, 0)), false))
                .hasMessageContaining("is the ground itself");
        assertThatThrownBy(() ->
                        service.add(WORLD, "flora", null, List.of(List.of(block(0, 61, 0, "$log", "tree2"))), false))
                .hasMessageContaining("$log");
        verify(draftService, never()).write(any(), anyInt(), any(), any());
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
                blocks.add(block(x, x < 20 ? 60 : 65, z, "grass", null));
            }
        }
        return LayerChunkData.builder().blocks(blocks).build();
    }

    private static WLayer layer(String name, boolean base) {
        return WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerDataId(name)
                .layerType(LayerType.GROUND)
                .baseGround(base)
                .epoches(List.of(0))
                .build();
    }

    private static LayerBlock block(int x, int y, int z, String type, String group) {
        return GroundEditService.block(vector(x, y, z), type, group);
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
