package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.DocumentSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.shared.generator.WFlatService;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.bson.Document;
import org.bson.types.Binary;
import org.springframework.stereotype.Service;

/** Import/export of flats, unique by layerDataId and flatId. */
@Service
public class FlatResourceSyncType extends DocumentSyncType {

    private static final List<String> BINARY_FIELDS = List.of("levels", "columns");

    private final LayerIdMapper layerIds;

    public FlatResourceSyncType(WFlatService flatService, LayerIdMapper layerIds, SyncDocuments documents) {
        super("flat", "flats", "flatId", flatService, documents);
        this.layerIds = layerIds;
    }

    @Override
    protected List<String> fileNames(Document doc) {
        return List.of(requireText(doc, "layerDataId"), requireText(doc, "flatId"));
    }

    @Override
    protected void upgrade(Document doc) {
        for (String field : BINARY_FIELDS) {
            Object value = doc.get(field) instanceof Document binary ? binary.get("data") : doc.get(field);
            if (value instanceof String text) {
                value = Base64.getMimeDecoder().decode(text);
            }
            if (value instanceof byte[] bytes) {
                doc.put(field, new Binary(bytes));
            }
        }
    }

    /** Connects the flats with the layers of the target world, these may have another layerDataId than in the files. */
    @Override
    protected UnaryOperator<Document> importMapping(Path dataPath, String targetWorldId) throws IOException {
        Map<String, String> layerDataIds = layerIds.mapToWorld(dataPath, targetWorldId);
        return doc -> {
            String layerDataId = doc.getString("layerDataId");
            doc.put("layerDataId", layerDataIds.getOrDefault(layerDataId, layerDataId));
            return doc;
        };
    }
}
