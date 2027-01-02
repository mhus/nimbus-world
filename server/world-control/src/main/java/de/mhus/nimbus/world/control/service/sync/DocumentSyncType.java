package de.mhus.nimbus.world.control.service.sync;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.sync.SyncDocumentStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;

/**
 * Base of all types which are stored as one YAML file per document. Exports the MongoDB documents
 * directly (preserves all fields) and finds the stored documents by their natural key, never by their {@code _id}.
 */
@RequiredArgsConstructor
@Slf4j
public abstract class DocumentSyncType implements ResourceSyncType {

    private static final String ID = "_id";

    private final String name;
    private final String directoryName;
    /** Field with the name of the document, unique together with what the type adds in {@link #fileNames}. */
    private final String keyField;

    private final SyncDocumentStore store;
    private final SyncDocuments documents;

    @Override
    public final String name() {
        return name;
    }

    /** Subdirectories and name without suffix of the file for a document. */
    protected List<String> fileNames(Document doc) {
        return List.of(requireText(doc, keyField));
    }

    /** What a document stands for, two documents must not have one of them in common. */
    protected Set<String> identities(Document doc) {
        return Set.of(String.join("\n", fileNames(doc)));
    }

    /** Brings a document of an older file into the current form. */
    protected void upgrade(Document doc) {}

    /** Creates the type specific change of the documents for one import run. */
    protected UnaryOperator<Document> importMapping(Path dataPath, String targetWorldId) throws IOException {
        return UnaryOperator.identity();
    }

    /** Whether a stored document without file is not removed by an import. */
    protected boolean isKept(Document doc) {
        return false;
    }

    @Override
    public ExportResult export(Path dataPath, WorldId worldId, boolean force, boolean removeOvertaken)
            throws IOException {
        SyncDirectory directory = new SyncDirectory(dataPath.resolve(directoryName));
        Files.createDirectories(directory.root());
        SyncTally tally = new SyncTally();
        Set<String> exported = new HashSet<>();

        for (Document doc : sorted(store.exportDocuments(worldId.getId()))) {
            try {
                Set<String> identities = identities(doc);
                documents.write(directory.claim(fileNames(doc), SyncDocuments.SUFFIX), doc);
                exported.addAll(identities);
                tally.written();
            } catch (Exception e) {
                tally.failed(describe(doc), e);
            }
        }

        boolean removeAll = removeOvertaken && !tally.hasFailures();
        for (Path file : directory.files(SyncDocuments.SUFFIX)) {
            // A second file for an exported document, e.g. from an earlier naming, would conflict on import
            if (!directory.isClaimed(file) && (removeAll || isSecondFile(file, exported))) {
                Files.delete(file);
                directory.deleteEmptyParents(file);
                tally.deleted(file);
            }
        }
        return tally.toExportResult();
    }

    private boolean isSecondFile(Path file, Set<String> exported) {
        try {
            return !Collections.disjoint(identities(readFile(file)), exported);
        } catch (Exception e) {
            log.warn("File is not readable, it is kept: {}", file, e);
            return false;
        }
    }

    @Override
    public ImportResult importData(
            Path dataPath, WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken)
            throws IOException {
        SyncDirectory directory = new SyncDirectory(dataPath.resolve(directoryName));
        SyncTally tally = new SyncTally();
        List<Path> files = directory.files(SyncDocuments.SUFFIX);
        if (files.isEmpty()) {
            log.info("No files for {} found", name);
            return tally.toImportResult();
        }

        String targetWorldId = SyncDocuments.targetWorldId(worldId, definition);
        UnaryOperator<Document> mapping = importMapping(dataPath, targetWorldId);
        Set<String> identities = new HashSet<>();
        Set<Object> present = new HashSet<>();

        for (Path file : files) {
            try {
                Document fileDoc = readFile(file);
                if (!Collections.disjoint(identities, identities(fileDoc))) {
                    throw new IOException("There is another file for the same document");
                }
                identities.addAll(identities(fileDoc));

                Document doc = mapping.apply(documents.toImport(fileDoc, definition, targetWorldId));
                Optional<Document> stored = store.findStoredDocument(doc);
                if (!force && stored.isPresent() && SyncDocuments.isNewer(stored.get(), doc)) {
                    log.debug("Skipping {} (DB is newer)", file);
                    present.add(stored.get().get(ID));
                    continue;
                }
                present.add(store.upsertDocument(doc).get(ID));
                tally.written();
            } catch (Exception e) {
                tally.failed(dataPath.relativize(file), e);
            }
        }

        if (removeOvertaken && !tally.hasFailures()) {
            for (Document doc : store.exportDocuments(targetWorldId)) {
                if (!present.contains(doc.get(ID)) && !isKept(doc)) {
                    store.deleteDocumentById(doc.get(ID));
                    tally.deleted(describe(doc));
                }
            }
        }
        return tally.toImportResult();
    }

    private Document readFile(Path file) throws IOException {
        Document doc = documents.read(file);
        upgrade(doc);
        String fileName = file.getFileName().toString();
        documents.repairKey(doc, keyField, fileName.substring(0, fileName.length() - SyncDocuments.SUFFIX.length()));
        return doc;
    }

    /** A stable order, so that the same documents always get the same file names. */
    private List<Document> sorted(List<Document> docs) {
        return docs.stream()
                .sorted(java.util.Comparator.comparing(doc -> Objects.toString(doc.get(keyField)) + doc.get(ID)))
                .toList();
    }

    private String describe(Document doc) {
        return name + " " + doc.get(keyField) + " (" + doc.get(ID) + ")";
    }

    /** The text in a field which is required to identify a document. */
    protected static String requireText(Document doc, String field) {
        if (doc.get(field) instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException("Document without " + field);
    }
}
