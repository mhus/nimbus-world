package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.sync.SyncDirectory;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.control.service.sync.SyncTally;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.WLayerModel;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;
import org.springframework.stereotype.Service;

/** Import/export of MODEL layers with their models as YAML files. */
@Service
public class ModelLayerResourceSyncType extends LayerSyncType {

    static final String DIRECTORY = "models";

    private static final String ID = "_id";
    private static final String NAME = "name";

    public ModelLayerResourceSyncType(WLayerService layerService, SyncDocuments documents) {
        super("model", DIRECTORY, LayerType.MODEL, layerService, documents);
    }

    @Override
    void exportContent(String worldId, String layerDataId, SyncDirectory directory, SyncTally tally) {
        List<WLayerModel> models = layerService.listModelSummaries(layerDataId).stream()
                .sorted(Comparator.comparing(model -> String.valueOf(model.getName())))
                .toList();
        for (WLayerModel summary : models) {
            try {
                Document model = layerService
                        .findModelDocument(summary.getId())
                        .orElseThrow(() -> new IOException("Model was deleted"));
                documents.write(directory.claim(List.of(requireText(model, NAME)), SyncDocuments.SUFFIX), model);
                tally.written();
            } catch (Exception e) {
                tally.failed(
                        "model " + summary.getName() + " of " + directory.root().getFileName(), e);
            }
        }
    }

    @Override
    List<Path> contentFiles(SyncDirectory directory) throws IOException {
        Path info = directory.root().resolve(INFO_FILE);
        return directory.files(SyncDocuments.SUFFIX).stream()
                .filter(file -> !file.equals(info))
                .toList();
    }

    @Override
    ImportedContent importContent(ImportedLayer layer, ExternalResourceDTO definition, boolean force, SyncTally tally)
            throws IOException {
        ImportedModels models = new ImportedModels(layer);
        Set<String> names = new HashSet<>();
        for (Path file : contentFiles(layer.directory())) {
            try {
                Document fileDoc = documents.read(file);
                String fileName = file.getFileName().toString();
                documents.repairKey(
                        fileDoc, NAME, fileName.substring(0, fileName.length() - SyncDocuments.SUFFIX.length()));
                if (!names.add(requireText(fileDoc, NAME))) {
                    throw new IOException("There is another file for the same model");
                }
                Document model = documents.toImport(fileDoc, definition, layer.worldId());
                model.put("layerDataId", layer.layerDataId());

                Optional<Document> stored = layerService.findStoredModelDocument(model);
                if (!force && stored.isPresent() && SyncDocuments.isNewer(stored.get(), model)) {
                    models.present.add(stored.get().get(ID).toString());
                    continue;
                }
                models.present.add(
                        layerService.upsertModelDocument(model).get(ID).toString());
                models.changed = true;
                tally.written();
            } catch (Exception e) {
                tally.failed(layer.directory().root().getParent().relativize(file), e);
            }
        }
        return models;
    }

    private final class ImportedModels implements ImportedContent {

        private final ImportedLayer layer;
        private final Set<String> present = new HashSet<>();
        private boolean changed;

        private ImportedModels(ImportedLayer layer) {
            this.layer = layer;
        }

        @Override
        public void removeOthers(SyncTally tally) {
            for (WLayerModel model : layerService.listModelSummaries(layer.layerDataId())) {
                if (!present.contains(model.getId())) {
                    layerService.deleteModelById(model.getId());
                    changed = true;
                    tally.deleted("model " + model.getName());
                }
            }
        }

        /** The terrain is calculated from the models, which may refer to models of other layers. */
        @Override
        public void finish(SyncTally tally) {
            if (!changed || WorldId.of(layer.worldId()).orElseThrow().isCollection()) {
                return;
            }
            try {
                layerService.recreateModelBasedLayer(layer.worldId(), layer.layerDataId(), true);
            } catch (Exception e) {
                tally.failed("terrain of layer " + layer.directory().root().getFileName(), e);
            }
        }
    }
}
