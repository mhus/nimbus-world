package de.mhus.nimbus.world.generator.composer.town;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerModel;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StructuresGeneratorServiceTest {

    private static final String WORLD_ID = "ymir:Mist";
    private static final String LAYER_DATA_ID = "data";

    @Mock
    private WLayerService layerService;

    @InjectMocks
    private StructuresGeneratorService service;

    private final WLayer layer =
            WLayer.builder().name("structures").layerDataId(LAYER_DATA_ID).build();

    @BeforeEach
    void models() {
        when(layerService.listModelSummaries(LAYER_DATA_ID))
                .thenReturn(List.of(
                        model("generated", StructuresGeneratorService.structureModelName("tavern", "2;-3", 0, -1)),
                        model("neighbor", StructuresGeneratorService.structureModelName("tavern", "12;-3", 0, -1)),
                        model("manual", "wohnhaus")));
    }

    @Test
    void clearsOnlyTheGeneratedBuildingsOfTheHexGrid() {
        assertThat(service.clearGeneratedStructures(hex(2, -3), layer)).isEqualTo(1);

        verify(layerService).deleteModelById("generated");
        verify(layerService, never()).deleteModelById("neighbor");
        verify(layerService, never()).deleteModelById("manual");
    }

    @Test
    void findsBuildingsThatAreLeft() {
        when(layerService.findByWorldIdAndName(WORLD_ID, "structures")).thenReturn(Optional.of(layer));

        assertThat(service.hasGeneratedStructures(WORLD_ID, hex(2, -3))).isTrue();
        assertThat(service.hasGeneratedStructures(WORLD_ID, hex(1, 1))).isFalse();
    }

    private static WLayerModel model(String id, String name) {
        return WLayerModel.builder().id(id).name(name).build();
    }

    private static HexVector2 hex(int q, int r) {
        return HexVector2.builder().q(q).r(r).build();
    }
}
