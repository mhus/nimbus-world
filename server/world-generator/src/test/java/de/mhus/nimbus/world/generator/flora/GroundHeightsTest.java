package de.mhus.nimbus.world.generator.flora;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GroundHeightsTest {

    private final WLayerService layerService = mock(WLayerService.class);
    private final WWorld world = new WWorld();
    private final WLayer layer =
            WLayer.builder().worldId("earth:town").layerDataId("ground").build();

    @BeforeEach
    void setUp() {
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        world.setPublicData(info);
        world.setGroundLevel(60);
        when(layerService.loadTerrainChunk(any(), any(), any())).thenReturn(Optional.empty());
        LayerChunkData chunk = LayerChunkData.builder()
                .blocks(List.of(
                        block(0, 40, "n:sa"),
                        block(0, 50, "n:o"),
                        block(1, 55, "n:g"),
                        block(2, 49, "n:o"),
                        block(2, 52, "n:g"),
                        block(3, 50, "n:o"),
                        block(4, 50, "n:o")))
                .heightData(Map.of("4,0", new int[] {30, 50}))
                .build();
        when(layerService.loadTerrainChunk("earth:town", "ground", "0:0")).thenReturn(Optional.of(chunk));
    }

    @Test
    void doesNotTakeWaterForGround() {
        GroundHeights heights = new GroundHeights(layerService, world, layer);

        assertThat(heights.find(0, 0)).isEqualTo(new HeightDataDto(40, 50, null));
        assertThat(FloraCategory.determine(40, 50, 50)).isEqualTo(FloraCategory.SEA);
        assertThat(heights.find(1, 0)).isEqualTo(new HeightDataDto(55, -1, null));
        assertThat(heights.find(2, 0)).isEqualTo(new HeightDataDto(52, -1, null));
        assertThat(heights.find(3, 0)).isEqualTo(new HeightDataDto(49, 50, null));
        assertThat(heights.find(4, 0)).isEqualTo(new HeightDataDto(30, 50, null));
        assertThat(heights.findBlock(0, 40, 0).getBlock().getBlockTypeId()).isEqualTo("n:sa");
        assertThat(heights.findBlock(3, 49, 0)).isNull();
    }

    @Test
    void usesTheDefaultWithoutGround() {
        assertThat(new GroundHeights(layerService, world, layer).find(100, 100))
                .isEqualTo(new HeightDataDto(60, -1, null));
        assertThat(new GroundHeights(layerService, world, null).find(0, 0)).isEqualTo(new HeightDataDto(60, -1, null));
    }

    private static LayerBlock block(int x, int y, String type) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(Vector3Int.builder().x(x).y(y).z(0).build())
                        .blockTypeId(type)
                        .build())
                .build();
    }
}
