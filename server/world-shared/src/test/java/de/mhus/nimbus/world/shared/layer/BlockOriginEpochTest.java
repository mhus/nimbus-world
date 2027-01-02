package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WChunkInfo;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** The same place can belong to different layers in different epochs. */
@ExtendWith(MockitoExtension.class)
class BlockOriginEpochTest {

    private static final String WORLD = "earth:town";
    private static final String CHUNK = "0:0";

    @Mock
    private WWorldService worldService;

    @Mock
    private WChunkService chunkService;

    @Mock
    private WLayerRepository layerRepository;

    @Mock
    private WLayerTerrainRepository terrainRepository;

    @Mock
    private WLayerModelRepository modelRepository;

    @Mock
    private LayerModelResolver modelResolver;

    @InjectMocks
    private WLayerService service;

    private final WLayer first = layer("houses", 0);
    private final WLayer second = layer("houses-1", 1);

    @BeforeEach
    void setUp() {
        WorldInfo info = new WorldInfo();
        info.setChunkSize(32);
        when(worldService.getByWorldId(WORLD))
                .thenReturn(Optional.of(WWorld.builder().publicData(info).build()));
        for (WLayer layer : List.of(first, second)) {
            WLayerModel model = WLayerModel.builder().name("gate").build();
            LayerBlock block = LayerBlock.builder()
                    .block(Block.builder().blockTypeId("n:s").build())
                    .build();
            lenient()
                    .when(layerRepository.findByWorldIdAndName(WORLD, layer.getName()))
                    .thenReturn(Optional.of(layer));
            lenient()
                    .when(layerRepository.findByWorldIdAndEpochesContainingOrderByOrderAsc(
                            WORLD, layer.getEpoches().getFirst()))
                    .thenReturn(List.of(layer));
            lenient()
                    .when(modelRepository.findByLayerDataIdAndName(layer.getLayerDataId(), "gate"))
                    .thenReturn(Optional.of(model));
            lenient().when(modelResolver.findBlock(model, 4, 70, 5)).thenReturn(Optional.of(block));
        }
        lenient()
                .when(terrainRepository.findByWorldIdAndLayerDataIdAndChunkKey(any(), any(), any()))
                .thenReturn(Optional.empty());
    }

    @Test
    void findsTheLayerOfTheEpoch() {
        WorldId world = WorldId.unchecked(WORLD);
        when(chunkService.getChunkInfo(world, CHUNK, 1)).thenReturn(Optional.of(info("houses-1:gate")));
        lenient().when(chunkService.getChunkInfo(world, CHUNK)).thenReturn(Optional.of(info("houses:gate")));

        assertThat(service.findBlockOrigin(WORLD, 4, 70, 5, 1).layer()).isSameAs(second);
        assertThat(service.findBlockOrigin(WORLD, 4, 70, 5, null).layer()).isSameAs(first);
    }

    private static WChunkInfo info(String layer) {
        return WChunkInfo.builder().blockLayers(Map.of("4,70,5", layer)).build();
    }

    private static WLayer layer(String name, int epoch) {
        return WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerType(LayerType.MODEL)
                .layerDataId(name + "-data")
                .epoches(List.of(epoch))
                .enabled(true)
                .build();
    }
}
