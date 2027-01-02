package de.mhus.nimbus.world.shared.sync;

import java.util.List;
import java.util.Optional;
import org.bson.Document;

/**
 * Raw document access of an owner service for import and export (world-control).
 * The ownership of the data stays with the service, the {@code _class} fields stay
 * untouched and the worldId is matched exactly as stored.
 */
public interface SyncDocumentStore {

    /** All documents of a world. */
    List<Document> exportDocuments(String worldId);

    /**
     * The stored document this one would replace, matched by its natural key and never by its {@code _id}.
     *
     * @throws IllegalArgumentException if the document has no complete natural key
     */
    Optional<Document> findStoredDocument(Document doc);

    /**
     * Replaces the stored document with the same natural key or inserts a new one.
     *
     * @return the saved document with its {@code _id}
     */
    Document upsertDocument(Document doc);

    /** Deletes a document by its raw {@code _id}. */
    void deleteDocumentById(Object id);
}
