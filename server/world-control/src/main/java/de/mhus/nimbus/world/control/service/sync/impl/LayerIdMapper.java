package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.SyncDirectory;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.stereotype.Component;

/** Finds the layers of the files in the target world of an import. */
@Component
@RequiredArgsConstructor
class LayerIdMapper {

    private final WLayerService layerService;
    private final SyncDocuments documents;

    /** The layerDataIds in the files with the ones of the layers with the same name in the world. */
    Map<String, String> mapToWorld(Path dataPath, String worldId) throws IOException {
        Map<String, String> result = new HashMap<>();
        for (String type : List.of(GroundLayerResourceSyncType.DIRECTORY, ModelLayerResourceSyncType.DIRECTORY)) {
            for (SyncDirectory directory : new SyncDirectory(dataPath.resolve(type)).directories()) {
                Path info = directory.root().resolve(LayerSyncType.INFO_FILE);
                if (!Files.isRegularFile(info)) {
                    continue;
                }
                Document layer = documents.read(info);
                String layerDataId = layer.getString("layerDataId");
                layer.put("worldId", worldId);
                layerService
                        .findStoredLayerDocument(layer)
                        .ifPresent(stored -> result.put(layerDataId, stored.getString("layerDataId")));
            }
        }
        return result;
    }
}
