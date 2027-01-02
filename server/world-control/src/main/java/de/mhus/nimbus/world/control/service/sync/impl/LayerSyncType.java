package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.sync.DocumentTransformer;
import de.mhus.nimbus.world.control.service.sync.ResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.SyncDirectory;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.control.service.sync.SyncTally;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;

/**
 * Base of the layer types. Each layer has its own directory with the layer document in {@value #INFO_FILE}
 * and the content of the layer next to it.
 */
@RequiredArgsConstructor
@Slf4j
abstract class LayerSyncType implements ResourceSyncType {

    static final String INFO_FILE = "_info.yaml";

    private static final String ID = "_id";
    private static final String NAME = "name";
    private static final String LAYER_DATA_ID = "layerDataId";

    private final String name;
    private final String directoryName;
    private final LayerType layerType;
    protected final WLayerService layerService;
    protected final SyncDocuments documents;

    /** A layer of the files with its counterpart in the database. */
    record ImportedLayer(SyncDirectory directory, String worldId, String layerDataId) {}

    /** What is left to do for the content of an imported layer. */
    interface ImportedContent {

        /** Removes the stored content without a file. */
        void removeOthers(SyncTally tally);

        /** Called when all layers are complete. */
        void finish(SyncTally tally);
    }

    /** Writes the content of a layer. */
    abstract void exportContent(String worldId, String layerDataId, SyncDirectory directory, SyncTally tally);

    /** Files of a layer directory which may be removed if they have no counterpart in the database. */
    abstract List<Path> contentFiles(SyncDirectory directory) throws IOException;

    /** Reads the content of a layer, failures are only counted. */
    abstract ImportedContent importContent(
            ImportedLayer layer, ExternalResourceDTO definition, boolean force, SyncTally tally) throws IOException;

    @Override
    public final String name() {
        return name;
    }

    @Override
    public ExportResult export(Path dataPath, WorldId worldId, boolean force, boolean removeOvertaken)
            throws IOException {
        SyncDirectory directory = new SyncDirectory(dataPath.resolve(directoryName));
        Files.createDirectories(directory.root());
        SyncTally tally = new SyncTally();
        Set<String> exported = new HashSet<>();
        List<SyncDirectory> layerDirectories = new ArrayList<>();

        for (Document layer : sorted(layerService.exportLayerDocuments(worldId.getId(), layerType))) {
            try {
                SyncDirectory layerDirectory = directory.claimDirectory(requireText(layer, NAME));
                documents.write(layerDirectory.claim(List.of("_info"), SyncDocuments.SUFFIX), layer);
                exported.add(layer.getString(NAME));
                layerDirectories.add(layerDirectory);
                tally.written();
                exportContent(worldId.getId(), requireText(layer, LAYER_DATA_ID), layerDirectory, tally);
            } catch (Exception e) {
                tally.failed("layer " + layer.get(NAME), e);
            }
        }

        boolean removeAll = removeOvertaken && !tally.hasFailures();
        for (SyncDirectory layerDirectory : directory.directories()) {
            if (!directory.isClaimed(layerDirectory.root())
                    && (removeAll || isSecondDirectory(layerDirectory, exported))) {
                layerDirectory.delete();
                tally.deleted(layerDirectory.root());
            }
        }
        if (removeAll) {
            for (SyncDirectory layerDirectory : layerDirectories) {
                removeOtherFiles(layerDirectory, tally);
            }
        }
        return tally.toExportResult();
    }

    private void removeOtherFiles(SyncDirectory directory, SyncTally tally) throws IOException {
        for (Path file : contentFiles(directory)) {
            if (!directory.isClaimed(file)) {
                Files.delete(file);
                directory.deleteEmptyParents(file);
                tally.deleted(file);
            }
        }
    }

    private boolean isSecondDirectory(SyncDirectory directory, Set<String> exported) {
        try {
            return exported.contains(readLayer(directory).getString(NAME));
        } catch (Exception e) {
            log.warn("Layer directory is not readable, it is kept: {}", directory.root(), e);
            return false;
        }
    }

    @Override
    public ImportResult importData(
            Path dataPath, WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken)
            throws IOException {
        SyncTally tally = new SyncTally();
        List<SyncDirectory> directories = new SyncDirectory(dataPath.resolve(directoryName)).directories();
        if (directories.isEmpty()) {
            log.info("No files for {} found", name);
            return tally.toImportResult();
        }

        String targetWorldId = SyncDocuments.targetWorldId(worldId, definition);
        Set<String> names = new HashSet<>();
        Set<Object> present = new HashSet<>();
        List<ImportedContent> contents = new ArrayList<>();

        for (SyncDirectory directory : directories) {
            try {
                Document fileDoc = readLayer(directory);
                if (!names.add(requireText(fileDoc, NAME))) {
                    throw new IOException("There is another directory for the same layer");
                }
                Document layer = documents.toImport(fileDoc, definition, targetWorldId);
                Optional<Document> stored = layerService.findStoredLayerDocument(layer);
                if (stored.isPresent()) {
                    requireSameType(stored.get());
                    present.add(stored.get().get(ID));
                    if (!force && SyncDocuments.isNewer(stored.get(), layer)) {
                        log.debug("Skipping layer {} (DB is newer)", directory.root());
                        continue;
                    }
                }
                requireSameType(layer);

                String layerDataId = layerService.resolveLayerDataId(layer);
                layer.put(LAYER_DATA_ID, layerDataId);
                present.add(layerService.upsertLayerDocument(layer).get(ID));
                tally.written();
                contents.add(importContent(
                        new ImportedLayer(directory, targetWorldId, layerDataId), definition, force, tally));
            } catch (Exception e) {
                tally.failed(dataPath.relativize(directory.root()), e);
            }
        }

        if (removeOvertaken && !tally.hasFailures()) {
            for (Document layer : layerService.exportLayerDocuments(targetWorldId, layerType)) {
                if (!present.contains(layer.get(ID))) {
                    removeLayer(layer, tally);
                }
            }
            contents.forEach(content -> content.removeOthers(tally));
        }
        contents.forEach(content -> content.finish(tally));
        return tally.toImportResult();
    }

    private void removeLayer(Document layer, SyncTally tally) {
        String description = "layer " + layer.get(NAME);
        try {
            layerService.deleteLayer(layer.getString("worldId"), layer.getString(NAME));
            tally.deleted(description);
        } catch (Exception e) {
            tally.failed(description, e);
        }
    }

    private void requireSameType(Document layer) throws IOException {
        if (!layerType.name().equals(layer.getString("layerType"))) {
            throw new IOException("Layer is of type " + layer.getString("layerType") + ", not " + layerType);
        }
    }

    private Document readLayer(SyncDirectory directory) throws IOException {
        Path info = directory.root().resolve(INFO_FILE);
        if (!Files.isRegularFile(info)) {
            throw new IOException("No " + INFO_FILE + " found");
        }
        Document layer = documents.read(info);
        documents.repairKey(layer, NAME, directory.root().getFileName().toString());
        DocumentTransformer.ensureEpoches(layer);
        return layer;
    }

    /** A stable order, so that the same documents always get the same file names. */
    static List<Document> sorted(List<Document> docs) {
        return docs.stream()
                .sorted(Comparator.comparing(doc -> String.valueOf(doc.get(NAME))))
                .toList();
    }

    static String requireText(Document doc, String field) {
        if (doc.get(field) instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException("Document without " + field);
    }
}
