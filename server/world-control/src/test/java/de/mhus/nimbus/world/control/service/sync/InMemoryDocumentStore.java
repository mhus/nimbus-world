package de.mhus.nimbus.world.control.service.sync;

import de.mhus.nimbus.world.shared.sync.SyncDocumentStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.bson.types.ObjectId;

/** A store with the given key fields in place of a database. Documents must have the same epochs to match. */
public class InMemoryDocumentStore implements SyncDocumentStore {

    public final List<Document> documents = new ArrayList<>();
    private final List<String> keyFields;

    public InMemoryDocumentStore(String... keyFields) {
        this.keyFields = List.of(keyFields);
    }

    @Override
    public List<Document> exportDocuments(String worldId) {
        List<Document> result = new ArrayList<>(documents.stream()
                .filter(doc -> worldId.equals(doc.get("worldId")))
                .map(Document::new)
                .toList());
        // The order of a database is not defined
        Collections.shuffle(result);
        return result;
    }

    @Override
    public Optional<Document> findStoredDocument(Document doc) {
        return documents.stream()
                .filter(stored -> keyOf(stored).equals(keyOf(doc)))
                .findFirst();
    }

    @Override
    public Document upsertDocument(Document doc) {
        Object id = findStoredDocument(doc).map(stored -> stored.get("_id")).orElseGet(ObjectId::new);
        deleteDocumentById(id);
        Document saved = new Document(doc);
        saved.put("_id", id);
        documents.add(saved);
        return saved;
    }

    @Override
    public void deleteDocumentById(Object id) {
        documents.removeIf(doc -> id.equals(doc.get("_id")));
    }

    private List<Object> keyOf(Document doc) {
        return keyFields.stream()
                .map(field ->
                        (Object) String.valueOf((Object) doc.getEmbedded(List.of(field.split("\\.")), Object.class)))
                .toList();
    }
}
