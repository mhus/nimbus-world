package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.layer.CollectableService.Area;
import de.mhus.nimbus.world.shared.layer.CollectableService.Options;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WItemService;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CollectableServiceTest {

    private static final String WORLD = "earth:town";
    private static final BlockPosition STONE = new BlockPosition(1, 5, 3);
    private static final CollectRule RULE = new CollectRule("100:iron_ore:1,10:_gold_:5", 60, null);
    private static final WLayer LAYER =
            WLayer.builder().worldId(WORLD).name("flora").layerDataId("flora").build();

    @Mock
    private VisibleBlockService blockService;

    @Mock
    private WBlockTypeService blockTypeService;

    @Mock
    private WItemService itemService;

    @Mock
    private GroundEditService groundService;

    @Mock
    private EditDraftService draftService;

    @Mock
    private WLayerService layerService;

    @Captor
    private ArgumentCaptor<List<Change>> drafted;

    private CollectableService service;

    @BeforeEach
    void setUp() {
        service = new CollectableService(blockService, blockTypeService, itemService, groundService, draftService);
        type("r:stone", Map.of("default", look(1)));
        type("r:ore", Map.of("default", look(1), "empty", look(2)));
        lenient()
                .when(blockService.draft(any()))
                .thenAnswer(call -> call.<List<Change>>getArgument(0).stream()
                        .map(Change::place)
                        .toList());
    }

    @Test
    void turnsAStoneIntoOre() {
        Block stone = visible(STONE, "r:stone", null);
        stone.setOffsets(List.of(0.5f));

        var result = service.set(WORLD, List.of(STONE), new Options(RULE, "r:ore", null), null);

        Block ore = changed();
        assertThat(ore.getBlockTypeId()).isEqualTo("r:ore");
        assertThat(ore.getOffsets()).containsExactly(0.5f);
        assertThat(ore.getMetadata().getInteractive()).isTrue();
        assertThat(ore.getMetadata().getServer())
                .isEqualTo(result.serverInfo())
                .containsEntry("action", "collect")
                .containsEntry("collectReward", "100:iron_ore:1,10:_gold_:5")
                .containsEntry("collectCooldown", "60");
        verify(itemService).requireExisting(any(), eq(java.util.Set.of("iron_ore")));
    }

    @Test
    void needsALookForTheEmptyBlock() {
        visible(STONE, "r:stone", null);

        assertThatThrownBy(() -> service.set(WORLD, List.of(STONE), new Options(RULE, null, null), null))
                .hasMessageContaining("r:stone defines no look for the status empty");
        verify(blockService, never()).draft(any());

        service.set(WORLD, List.of(STONE), new Options(RULE, null, "0"), null);
        BlockModifier empty = changed().getModifiers().get("empty");
        assertThat(empty.getVisibility().getShape()).isEqualTo(Shape.INVISIBLE.getTsIndex());
        assertThat(empty.getPhysics().getSolid()).isFalse();
    }

    @Test
    void aBlockThatIsNeverEmptyNeedsNoLook() {
        visible(STONE, "r:stone", null);

        service.set(WORLD, List.of(STONE), new Options(new CollectRule("100:stone:1", 0, null), null, null), null);

        assertThat(changed().getModifiers()).isNull();
    }

    @Test
    void refusesWhatWouldBreak() {
        visible(STONE, "r:stone", Map.of("action", "door"));
        Options options = new Options(RULE, null, "r:ore");

        assertThatThrownBy(() -> service.set(WORLD, List.of(STONE), options, null))
                .hasMessageContaining("already does something");
        assertThatThrownBy(() -> service.remove(WORLD, List.of(STONE), null))
                .hasMessageContaining("can not be collected");
        doThrow(new IllegalArgumentException("Unknown items: iron_ore"))
                .when(itemService)
                .requireExisting(any(), any());
        assertThatThrownBy(() -> service.set(WORLD, List.of(STONE), options, null))
                .hasMessageContaining("Unknown items");
        verify(blockService, never()).draft(any());
    }

    @Test
    void removesOnlyWhatIsNeededToCollect() {
        Block ore = visible(STONE, "r:ore", RULE.toServerInfo());
        ore.setModifiers(new HashMap<>(Map.of("empty", look(3), "default", look(4))));

        service.remove(WORLD, List.of(STONE), null);

        assertThat(changed().getMetadata()).isNull();
        assertThat(changed().getModifiers()).containsOnlyKeys("default");
    }

    @Test
    void findsTheBlocksInAnArea() {
        when(groundService.requireGroundLayer(WORLD, "flora", null)).thenReturn(LAYER);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        WWorld world = new WWorld();
        world.setWorldId(WORLD);
        world.setPublicData(info);
        when(layerService.loadTerrainChunk(eq(WORLD), eq("flora"), anyString()))
                .thenAnswer(call -> "0:0".equals(call.getArgument(2))
                        ? Optional.of(LayerChunkData.builder()
                                .blocks(List.of(stored(1, 5, "r:ore"), stored(2, 5, "r:stone"), stored(12, 5, "r:ore")))
                                .build())
                        : Optional.empty());
        when(draftService.openTerrain(LAYER, 0))
                .thenReturn(new DraftedTerrain(layerService, LAYER, world, List.of(stored(3, 5, "r:ore"))));
        Options options = new Options(RULE, null, null);

        service.set(WORLD, new Area("flora", -5, 0, 10, 10, List.of("r:ore")), options, null);

        verify(blockService).draft(drafted.capture());
        assertThat(drafted.getValue())
                .extracting(change -> change.block().getPosition().getX())
                .containsExactly(1, 3);
        assertThatThrownBy(() -> service.set(WORLD, new Area("flora", 0, 0, 10, 10, List.of("r:rose")), options, null))
                .hasMessageContaining("none of these blocks");
    }

    @Test
    void checksTheReward() {
        assertThatThrownBy(() -> new CollectRule("apple", null, null)).hasMessageContaining("probability:item");
        assertThatThrownBy(() -> new CollectRule("101:apple:1", null, null)).hasMessageContaining("101:apple:1");
        assertThatThrownBy(() -> new CollectRule(" ", null, null)).hasMessageContaining("reward is needed");
        assertThatThrownBy(() -> new CollectRule("1:apple:1", -1, null)).hasMessageContaining("cooldown");
        assertThatThrownBy(() -> new CollectRule("1:apple:1", 1, "default")).hasMessageContaining("status of its own");
        assertThat(new CollectRule("1:apple:1, 5:_exp_:3", null, "bare").toServerInfo())
                .containsEntry("collectCooldown", "600")
                .containsEntry("collectStatus", "bare");
    }

    private Block changed() {
        verify(blockService).draft(drafted.capture());
        return drafted.getValue().getFirst().block();
    }

    private Block visible(BlockPosition position, String type, Map<String, String> serverInfo) {
        LayerBlock block = stored(position.x(), position.z(), type);
        if (serverInfo != null) {
            BlockMetadata metadata = new BlockMetadata();
            metadata.setServer(serverInfo);
            metadata.setInteractive(true);
            block.getBlock().setMetadata(metadata);
        }
        when(blockService.require(eq(WORLD), any(), any())).thenReturn(new Place(LAYER, null, 0, false, block));
        return block.getBlock();
    }

    private static LayerBlock stored(int x, int z, String type) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(Vector3Int.builder().x(x).y(5).z(z).build())
                        .blockTypeId(type)
                        .build())
                .build();
    }

    private void type(String name, Map<String, BlockModifier> modifiers) {
        lenient()
                .when(blockTypeService.findByBlockId(any(), eq(name)))
                .thenReturn(Optional.of(WBlockType.builder()
                        .publicData(BlockType.builder()
                                .name(name)
                                .modifiers(modifiers)
                                .build())
                        .build()));
    }

    private static BlockModifier look(int shape) {
        BlockModifier modifier = new BlockModifier();
        modifier.setVisibility(VisibilityModifier.builder().shape(shape).build());
        return modifier;
    }
}
