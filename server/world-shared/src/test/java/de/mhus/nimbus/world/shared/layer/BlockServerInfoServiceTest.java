package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.EditDraftService.DraftBlock;
import java.util.Collection;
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
class BlockServerInfoServiceTest {

    private static final String WORLD = "earth:town";
    private static final Map<String, String> DOOR = Map.of("action", "door", "value", "toggle");
    private static final Vector3Int POSITION = position(4, 70, 5);

    @Mock
    private WLayerService layerService;

    @Mock
    private EditDraftService draftService;

    @Captor
    private ArgumentCaptor<Collection<LayerBlock>> written;

    private final WLayer ground = layer("ground", LayerType.GROUND);
    private final WLayer structures = layer("structures", LayerType.MODEL);
    private BlockServerInfoService service;

    @BeforeEach
    void setUp() {
        service = new BlockServerInfoService(new VisibleBlockService(layerService, draftService));
        lenient().when(layerService.findByWorldId(WORLD, 0)).thenReturn(List.of(ground, structures));
        lenient().when(draftService.findBlock(any(), anyInt(), any())).thenReturn(Optional.empty());
    }

    @Test
    void writesIntoTheLayerOfTheBlock() {
        LayerBlock stored = block("stone", POSITION);
        stored.setGroup("house");
        stored.getBlock().setLevel(3);
        stored.getBlock()
                .setMetadata(BlockMetadata.builder().title("Front door").build());
        store(ground, new WLayerTerrain(), null, stored);

        var result = service.set(WORLD, 4, 70, 5, DOOR, true, null, null);

        verify(draftService).write(eq(ground), eq(0), eq(null), written.capture());
        LayerBlock draft = written.getValue().iterator().next();
        assertThat(draft.getGroup()).isEqualTo("house");
        assertThat(draft.getBlock().getPosition()).isEqualTo(POSITION);
        assertThat(draft.getBlock().getLevel()).isEqualTo(3);
        assertThat(draft.getBlock().getMetadata())
                .returns("Front door", BlockMetadata::getTitle)
                .returns(DOOR, BlockMetadata::getServer)
                .returns(true, BlockMetadata::getInteractive);
        assertThat(stored.getBlock().getMetadata().getServer()).isNull();
        assertThat(result)
                .isEqualTo(new BlockServerInfoService.ServerInfoState(
                        "ground", null, 0, true, "stone", "Front door", true, DOOR));
    }

    @Test
    void setsAndRemovesTheTitle() {
        store(ground, new WLayerTerrain(), null, block("sign", POSITION));

        assertThat(service.set(WORLD, 4, 70, 5, DOOR, true, "To the forest", null)
                        .title())
                .isEqualTo("To the forest");
        assertThat(service.set(WORLD, 4, 70, 5, Map.of(), false, "To the forest", null)
                        .title())
                .isEqualTo("To the forest");
        assertThat(service.set(WORLD, 4, 70, 5, DOOR, true, "", null).title()).isNull();
    }

    @Test
    void writesAModelBlockAtItsPlaceInTheWorld() {
        WLayerModel house = new WLayerModel();
        house.setName("house");
        house.setMountX(1);
        house.setMountY(70);
        house.setMountZ(5);
        store(structures, null, house, block("door", position(3, 0, 0)));

        assertThat(service.set(WORLD, 4, 70, 5, DOOR, false, null, null))
                .returns("house", BlockServerInfoService.ServerInfoState::model)
                .returns(false, BlockServerInfoService.ServerInfoState::interactive);

        verify(draftService).write(eq(structures), eq(0), eq("house"), written.capture());
        assertThat(written.getValue().iterator().next().getBlock().getPosition())
                .isEqualTo(POSITION);
    }

    @Test
    void keepsWhatIsDraftedForTheBlock() {
        store(ground, new WLayerTerrain(), null, block("stone", POSITION));
        draft(structures, "tower", block("door", POSITION));

        assertThat(service.set(WORLD, 4, 70, 5, DOOR, true, null, null))
                .returns("structures", BlockServerInfoService.ServerInfoState::layer)
                .returns("tower", BlockServerInfoService.ServerInfoState::model)
                .returns("door", BlockServerInfoService.ServerInfoState::block);
        verify(draftService).write(eq(structures), eq(0), eq("tower"), any());
    }

    @Test
    void needsTheModelOnlyWithoutADraft() {
        store(structures, new WLayerTerrain(), null, block("pane", POSITION));

        assertThatThrownBy(() -> service.find(WORLD, 4, 70, 5, null)).hasMessageContaining("is unknown");
        draft(structures, "house", block("window", POSITION));
        assertThat(service.find(WORLD, 4, 70, 5, null).model()).isEqualTo("house");
    }

    @Test
    void ignoresDraftsBelowTheBlock() {
        WLayerModel house = new WLayerModel();
        house.setName("house");
        store(structures, new WLayerTerrain(), house, block("door", POSITION));
        lenient()
                .when(draftService.findBlock(eq(ground), anyInt(), any()))
                .thenReturn(Optional.of(new DraftBlock(null, block("stone", POSITION))));

        assertThat(service.find(WORLD, 4, 70, 5, null))
                .isEqualTo(new BlockServerInfoService.ServerInfoState(
                        "structures", "house", 0, false, "door", null, false, Map.of()));
    }

    @Test
    void removesTheServerInfo() {
        LayerBlock stored = block("door", POSITION);
        stored.getBlock()
                .setMetadata(
                        BlockMetadata.builder().server(DOOR).interactive(true).build());
        store(ground, new WLayerTerrain(), null, stored);

        service.set(WORLD, 4, 70, 5, Map.of(), false, null, null);

        verify(draftService).write(eq(ground), eq(0), eq(null), written.capture());
        assertThat(written.getValue().iterator().next().getBlock().getMetadata())
                .isNull();
    }

    @Test
    void needsABlock() {
        assertThatThrownBy(() -> service.set(WORLD, 4, 70, 5, DOOR, true, null, null))
                .hasMessageContaining("No block at");
        store(ground, new WLayerTerrain(), null, block("stone", POSITION));
        draft(ground, null, block("0", POSITION));
        assertThatThrownBy(() -> service.set(WORLD, 4, 70, 5, DOOR, true, null, null))
                .hasMessageContaining("No block at");
        assertThatThrownBy(() -> service.set(WORLD, 4, 70, 5, DOOR, true, null, 7))
                .hasMessageContaining("epoch 7");
        verify(draftService, never()).write(any(), anyInt(), any(), any());
    }

    private void store(WLayer layer, WLayerTerrain terrain, WLayerModel model, LayerBlock block) {
        lenient()
                .when(layerService.findBlockOrigin(eq(WORLD), eq(4), eq(70), eq(5), any()))
                .thenReturn(new WLayerService.BlockOrigin(layer, terrain, model, block));
    }

    private void draft(WLayer layer, String model, LayerBlock block) {
        lenient()
                .when(draftService.findBlock(layer, 0, POSITION))
                .thenReturn(Optional.of(new DraftBlock(model, block)));
    }

    private static WLayer layer(String name, LayerType type) {
        return WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerDataId(name)
                .layerType(type)
                .enabled(true)
                .epoches(List.of(0))
                .build();
    }

    private static LayerBlock block(String type, Vector3Int position) {
        return LayerBlock.builder()
                .block(Block.builder().blockTypeId(type).position(position).build())
                .build();
    }

    private static Vector3Int position(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
