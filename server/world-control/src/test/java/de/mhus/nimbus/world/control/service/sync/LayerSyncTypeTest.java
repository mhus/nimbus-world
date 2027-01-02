package de.mhus.nimbus.world.control.service.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.config.YamlMapperConfig;
import de.mhus.nimbus.world.control.service.sync.impl.GroundLayerResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.impl.ModelLayerResourceSyncType;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.WLayerModel;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrain;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class LayerSyncTypeTest {

    private static final WorldId WORLD = WorldId.of("test:source").orElseThrow();
    private static final String TARGET = "test:target";

    @TempDir
    Path dataPath;

    private final WLayerService layers = mock(WLayerService.class);
    private final SyncDocuments documents =
            new SyncDocuments(new YamlMapperConfig().syncYamlMapper(), new DocumentTransformer());
    private final ResourceSyncType ground = new GroundLayerResourceSyncType(layers, documents, new JsonMapper());
    private final ResourceSyncType model = new ModelLayerResourceSyncType(layers, documents);
    private final ExternalResourceDTO definition =
            ExternalResourceDTO.builder().worldId(TARGET).build();

    private final Document storedLayer = new Document("_id", new ObjectId());
    private final Document storedModel = new Document("_id", new ObjectId());

    @BeforeEach
    void setUp() throws Exception {
        when(layers.exportLayerDocuments(WORLD.getId(), LayerType.GROUND))
                .thenReturn(List.of(layer("terrain", LayerType.GROUND)));
        when(layers.exportLayerDocuments(WORLD.getId(), LayerType.MODEL))
                .thenReturn(List.of(layer("houses", LayerType.MODEL)));
        when(layers.findTerrainsByWorldIdAndLayerDataId(WORLD.getId(), "source-id"))
                .thenReturn(List.of(chunk("1:-2"), chunk("250:3")));
        when(layers.loadTerrainChunkRawJson(any())).thenAnswer(call -> {
            String[] key =
                    call.getArgument(0, WLayerTerrain.class).getChunkKey().split(":");
            return "{\"cx\":" + key[0] + ",\"cz\":" + key[1] + ",\"blocks\":[]}";
        });
        when(layers.listModelSummaries("source-id")).thenReturn(List.of(summary("mill-id", "mill")));
        when(layers.findModelDocument("mill-id"))
                .thenReturn(Optional.of(new Document("name", "mill").append("layerDataId", "source-id")));
        when(layers.resolveLayerDataId(any())).thenReturn("target-id");
        when(layers.upsertLayerDocument(any())).thenReturn(storedLayer);
        when(layers.upsertModelDocument(any())).thenReturn(storedModel);
    }

    @Test
    void chunksAreImportedIntoTheLayerOfTheTargetWorld() throws Exception {
        assertThat(ground.export(dataPath, WORLD, true, true).failures()).isEmpty();
        when(layers.exportLayerDocuments(TARGET, LayerType.GROUND)).thenReturn(List.of(storedLayer));
        when(layers.findTerrainChunkKeys(TARGET, "target-id")).thenReturn(List.of("1:-2", "9:9"));

        var result = ground.importData(dataPath, WORLD, definition, true, true);

        assertThat(result.failures()).isEmpty();
        assertThat(result.imported()).isEqualTo(3);
        verify(layers)
                .upsertLayerDocument(argThat(
                        doc -> "target-id".equals(doc.get("layerDataId")) && TARGET.equals(doc.get("worldId"))));
        verify(layers).saveTerrainChunk(eq(TARGET), eq("target-id"), eq("1:-2"), any());
        verify(layers).saveTerrainChunk(eq(TARGET), eq("target-id"), eq("250:3"), any());
        verify(layers).deleteTerrainChunk(TARGET, "target-id", "9:9");
        verify(layers, never()).deleteLayer(anyString(), anyString());
    }

    @Test
    void chunkFilesWithoutChunkAreRemoved() throws Exception {
        ground.export(dataPath, WORLD, true, true);
        when(layers.findTerrainsByWorldIdAndLayerDataId(WORLD.getId(), "source-id"))
                .thenReturn(List.of(chunk("1:-2")));

        ground.export(dataPath, WORLD, true, true);

        assertThat(dataPath.resolve("ground/terrain/0_0/chunk_1_-2.json")).exists();
        assertThat(dataPath.resolve("ground/terrain/2_0")).doesNotExist();
    }

    @Test
    void aBrokenChunkPreventsRemoval() throws Exception {
        ground.export(dataPath, WORLD, true, true);
        Files.writeString(dataPath.resolve("ground/terrain/2_0/chunk_250_3.json"), "{");
        when(layers.exportLayerDocuments(TARGET, LayerType.GROUND))
                .thenReturn(List.of(new Document("_id", new ObjectId()).append("name", "other")));
        when(layers.findTerrainChunkKeys(TARGET, "target-id")).thenReturn(List.of("9:9"));

        var result = ground.importData(dataPath, WORLD, definition, true, true);

        assertThat(result.failures()).hasSize(1);
        verify(layers, never()).deleteTerrainChunk(anyString(), anyString(), anyString());
        verify(layers, never()).deleteLayer(anyString(), anyString());
    }

    @Test
    void aNewerLayerKeepsItsContent() throws Exception {
        ground.export(dataPath, WORLD, true, true);
        storedLayer.append("layerType", "GROUND").append("updatedAt", new Date(5000));
        when(layers.findStoredLayerDocument(any())).thenReturn(Optional.of(storedLayer));
        when(layers.exportLayerDocuments(TARGET, LayerType.GROUND)).thenReturn(List.of(storedLayer));

        var result = ground.importData(dataPath, WORLD, definition, false, true);

        assertThat(result.imported()).isZero();
        verify(layers, never()).saveTerrainChunk(anyString(), anyString(), anyString(), any());
        verify(layers, never()).deleteTerrainChunk(anyString(), anyString(), anyString());
        verify(layers, never()).deleteLayer(anyString(), anyString());
    }

    @Test
    void aLayerOfAnotherTypeIsNotReplaced() throws Exception {
        ground.export(dataPath, WORLD, true, true);
        when(layers.findStoredLayerDocument(any())).thenReturn(Optional.of(storedLayer.append("layerType", "MODEL")));

        assertThat(ground.importData(dataPath, WORLD, definition, true, true).failures())
                .hasSize(1);
        verify(layers, never()).upsertLayerDocument(any());
    }

    @Test
    void terrainIsCalculatedFromTheImportedModels() throws Exception {
        assertThat(model.export(dataPath, WORLD, true, true).failures()).isEmpty();
        when(layers.exportLayerDocuments(TARGET, LayerType.MODEL)).thenReturn(List.of(storedLayer));
        when(layers.listModelSummaries("target-id"))
                .thenReturn(List.of(summary(storedModel.get("_id").toString(), "mill"), summary("other-id", "other")));

        var result = model.importData(dataPath, WORLD, definition, true, true);

        assertThat(result.failures()).isEmpty();
        verify(layers)
                .upsertModelDocument(
                        argThat(doc -> "mill".equals(doc.get("name")) && "target-id".equals(doc.get("layerDataId"))));
        verify(layers).deleteModelById("other-id");
        verify(layers).recreateModelBasedLayer(TARGET, "target-id", true);
    }

    @Test
    void collectionsHaveNoTerrain() throws Exception {
        model.export(dataPath, WORLD, true, true);
        definition.setWorldId("@region:test");

        assertThat(model.importData(dataPath, WORLD, definition, true, false).failures())
                .isEmpty();
        verify(layers, never()).recreateModelBasedLayer(anyString(), anyString(), anyBoolean());
    }

    private static Document layer(String name, LayerType type) {
        return new Document("_id", new ObjectId())
                .append("name", name)
                .append("worldId", WORLD.getId())
                .append("layerType", type.name())
                .append("layerDataId", "source-id")
                .append("updatedAt", new Date(1000));
    }

    private static WLayerModel summary(String id, String name) {
        return WLayerModel.builder().id(id).name(name).build();
    }

    private static WLayerTerrain chunk(String key) {
        return WLayerTerrain.builder().chunkKey(key).storageId("storage").build();
    }
}
