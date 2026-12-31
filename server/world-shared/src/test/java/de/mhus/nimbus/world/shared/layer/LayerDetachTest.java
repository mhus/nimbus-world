package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.storage.StorageService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LayerDetachTest {

    private static final String WORLD = "earth:town";

    @Mock
    private WLayerRepository layerRepository;

    @Mock
    private WLayerTerrainRepository terrainRepository;

    @Mock
    private WLayerModelRepository modelRepository;

    @Mock
    private StorageService storageService;

    @InjectMocks
    private WLayerService service;

    @Captor
    private ArgumentCaptor<List<WLayerTerrain>> terrains;

    @Captor
    private ArgumentCaptor<List<WLayerModel>> models;

    private final WLayer ground = layer("ground", LayerType.GROUND);
    private final WLayer houses = layer("houses", LayerType.MODEL);

    @BeforeEach
    void setUp() {
        lenient().when(layerRepository.findByWorldIdAndName(any(), any())).thenReturn(Optional.empty());
        lenient().when(layerRepository.findByWorldIdAndName(WORLD, "ground")).thenReturn(Optional.of(ground));
        lenient().when(layerRepository.findByWorldIdAndName(WORLD, "houses")).thenReturn(Optional.of(houses));
        lenient().when(layerRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        lenient()
                .when(terrainRepository.findByWorldIdAndLayerDataId(WORLD, "ground-data"))
                .thenReturn(List.of(WLayerTerrain.builder()
                        .worldId(WORLD)
                        .layerDataId("ground-data")
                        .chunkKey("1:2")
                        .storageId("stored")
                        .compressed(true)
                        .build()));
        lenient().when(storageService.duplicate("stored", WORLD)).thenReturn("copied");
    }

    @Test
    void laterEpochsGetTheirOwnTerrain() {
        WLayer detached = service.detachEpoches(WORLD, "ground", List.of(1, 2), "ground-1");

        assertThat(ground.getEpoches()).containsExactly(0);
        assertThat(detached.getEpoches()).containsExactly(1, 2);
        assertThat(detached.getOrigin()).isEqualTo("ground");
        assertThat(detached.isBaseGround()).isTrue();
        assertThat(detached.getLayerDataId()).isNotEqualTo("ground-data");
        verify(terrainRepository).saveAll(terrains.capture());
        assertThat(terrains.getValue()).singleElement().satisfies(copy -> {
            assertThat(copy.getLayerDataId()).isEqualTo(detached.getLayerDataId());
            assertThat(copy.getChunkKey()).isEqualTo("1:2");
            assertThat(copy.getStorageId()).isEqualTo("copied");
            assertThat(copy.isCompressed()).isTrue();
        });
    }

    @Test
    void copiesTheModelsOfALayer() {
        when(modelRepository.findByLayerDataIdOrderByOrder("houses-data"))
                .thenReturn(List.of(WLayerModel.builder()
                        .id("model")
                        .name("mill")
                        .layerDataId("houses-data")
                        .mountX(7)
                        .build()));

        WLayer detached = service.detachEpoches(WORLD, "houses", List.of(2), "houses-2");

        verify(modelRepository).saveAll(models.capture());
        assertThat(models.getValue()).singleElement().satisfies(copy -> {
            assertThat(copy.getId()).isNull();
            assertThat(copy.getName()).isEqualTo("mill");
            assertThat(copy.getMountX()).isEqualTo(7);
            assertThat(copy.getLayerDataId()).isEqualTo(detached.getLayerDataId());
        });
    }

    @Test
    void oneEpochHasToStay() {
        assertThatThrownBy(() -> service.detachEpoches(WORLD, "ground", List.of(0, 1, 2), "ground-0"))
                .hasMessageContaining("separate already");
        assertThatThrownBy(() -> service.detachEpoches(WORLD, "ground", List.of(3), "ground-3"))
                .hasMessageContaining("belongs to the epochs");
        verify(layerRepository, never()).save(any());
        verify(storageService, never()).duplicate(anyString(), anyString());
        verify(terrainRepository, never()).saveAll(anyIterable());
    }

    @Test
    void aNameMeansTheLayerOfTheEpoch() {
        WLayer later = layer("ground-1", LayerType.GROUND);
        later.setOrigin("ground");
        when(layerRepository.findByWorldIdAndEpochesContainingOrderByOrderAsc(WORLD, 1))
                .thenReturn(List.of(later));

        assertThat(service.findByWorldIdAndName(WORLD, "ground", 1)).contains(later);
        assertThat(service.findByWorldIdAndName(WORLD, "ground-1", 1)).contains(later);
    }

    private static WLayer layer(String name, LayerType type) {
        return WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerType(type)
                .layerDataId(name + "-data")
                .baseGround(type == LayerType.GROUND)
                .epoches(new ArrayList<>(List.of(0, 1, 2)))
                .build();
    }
}
