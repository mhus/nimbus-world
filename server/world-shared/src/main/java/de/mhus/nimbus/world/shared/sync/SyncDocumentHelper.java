package de.mhus.nimbus.world.shared.sync;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/**
 * Shared logic of the {@link SyncDocumentStore} implementations. The collection is always
 * resolved from the entity class of the calling owner service.
 */
public final class SyncDocumentHelper {

    private static final String ID = "_id";
    private static final String WORLD_ID = "worldId";
    private static final String EPOCHES = "epoches";

    private SyncDocumentHelper() {}

    /** All documents of a world. */
    public static List<Document> export(MongoTemplate mongoTemplate, Class<?> entityClass, String worldId) {
        return mongoTemplate.find(
                new Query(Criteria.where(WORLD_ID).is(worldId)),
                Document.class,
                mongoTemplate.getCollectionName(entityClass));
    }

    /** The document with the same values in the key fields. */
    public static Optional<Document> find(
            MongoTemplate mongoTemplate, Class<?> entityClass, Document doc, String... keyFields) {
        return Optional.ofNullable(mongoTemplate.findOne(
                keyQuery(doc, keyFields), Document.class, mongoTemplate.getCollectionName(entityClass)));
    }

    /** Saves the document in place of the one with the same key fields or as a new one. */
    public static Document upsert(
            MongoTemplate mongoTemplate, Class<?> entityClass, Document doc, String... keyFields) {
        Optional<Document> stored = find(mongoTemplate, entityClass, doc, keyFields);
        return saveAs(mongoTemplate, entityClass, doc, stored.orElse(null));
    }

    /** Deletes a document by its raw {@code _id}. */
    public static void deleteById(MongoTemplate mongoTemplate, Class<?> entityClass, Object id) {
        mongoTemplate.remove(new Query(Criteria.where(ID).is(id)), mongoTemplate.getCollectionName(entityClass));
    }

    /**
     * The document with the same values in the key fields and the same epochs, otherwise the latest one
     * which shares an epoch with it. Documents without epochs are valid in all of them.
     */
    public static Optional<Document> findInEpochs(
            MongoTemplate mongoTemplate, Class<?> entityClass, Document doc, String... keyFields) {
        List<Document> overlapping = findOverlapping(mongoTemplate, entityClass, doc, keyFields);
        return sameEpochs(overlapping, doc)
                .or(() -> overlapping.stream().max(Comparator.comparing(SyncDocumentHelper::updatedAt)));
    }

    /**
     * Saves the document in place of the one with the same key fields and epochs. Other documents with the
     * same key keep only the epochs this one does not have and are deleted if none is left.
     */
    public static Document upsertInEpochs(
            MongoTemplate mongoTemplate, Class<?> entityClass, Document doc, String... keyFields) {
        Set<Integer> epochs = epochsOf(doc);
        if (epochs.isEmpty()) {
            throw new IllegalArgumentException("Document without epochs");
        }
        List<Document> overlapping = findOverlapping(mongoTemplate, entityClass, doc, keyFields);
        Document replaced = sameEpochs(overlapping, doc)
                .or(() -> overlapping.stream()
                        .filter(stored -> epochs.containsAll(epochsOf(stored)))
                        .findFirst())
                .orElse(null);

        Document saved = saveAs(mongoTemplate, entityClass, doc, replaced);
        for (Document stored : overlapping) {
            if (stored.get(ID).equals(saved.get(ID))) {
                continue;
            }
            Set<Integer> remaining = epochsOf(stored);
            remaining.removeAll(epochs);
            if (remaining.isEmpty()) {
                deleteById(mongoTemplate, entityClass, stored.get(ID));
            } else {
                mongoTemplate.updateFirst(
                        new Query(Criteria.where(ID).is(stored.get(ID))),
                        new Update().set(EPOCHES, remaining.stream().sorted().toList()),
                        mongoTemplate.getCollectionName(entityClass));
            }
        }
        return saved;
    }

    private static List<Document> findOverlapping(
            MongoTemplate mongoTemplate, Class<?> entityClass, Document doc, String... keyFields) {
        Set<Integer> epochs = epochsOf(doc);
        return mongoTemplate
                .find(keyQuery(doc, keyFields), Document.class, mongoTemplate.getCollectionName(entityClass))
                .stream()
                .filter(stored -> {
                    Set<Integer> storedEpochs = epochsOf(stored);
                    return storedEpochs.isEmpty() || storedEpochs.stream().anyMatch(epochs::contains);
                })
                .toList();
    }

    private static Optional<Document> sameEpochs(List<Document> candidates, Document doc) {
        Set<Integer> epochs = epochsOf(doc);
        return candidates.stream()
                .filter(stored -> epochsOf(stored).equals(epochs))
                .findFirst();
    }

    private static Set<Integer> epochsOf(Document doc) {
        Set<Integer> epochs = new HashSet<>();
        for (Number epoch : doc.getList(EPOCHES, Number.class, List.of())) {
            epochs.add(epoch.intValue());
        }
        return epochs;
    }

    private static Instant updatedAt(Document doc) {
        return doc.get("updatedAt") instanceof Date date ? date.toInstant() : Instant.EPOCH;
    }

    private static Query keyQuery(Document doc, String... keyFields) {
        List<Criteria> criteria = new ArrayList<>();
        for (String field : keyFields) {
            Object value = doc.getEmbedded(List.of(field.split("\\.")), Object.class);
            if (value == null || "".equals(value)) {
                throw new IllegalArgumentException("Document without " + field);
            }
            criteria.add(Criteria.where(field).is(value));
        }
        return new Query(new Criteria().andOperator(criteria));
    }

    private static Document saveAs(MongoTemplate mongoTemplate, Class<?> entityClass, Document doc, Document replaced) {
        doc.remove(ID);
        if (replaced != null) {
            doc.put(ID, replaced.get(ID));
        }
        return mongoTemplate.save(doc, mongoTemplate.getCollectionName(entityClass));
    }
}
