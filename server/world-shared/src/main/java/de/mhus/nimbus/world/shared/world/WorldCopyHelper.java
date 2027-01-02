package de.mhus.nimbus.world.shared.world;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

/**
 * Copies the documents of a world into another one for the services that own them. Works on raw documents, so a copy
 * has every field of the original, also those that are added to an entity later.
 */
public final class WorldCopyHelper {

    private static final int BATCH = 200;

    private WorldCopyHelper() {}

    /** @see #copy(MongoTemplate, Class, String, String, Consumer) */
    public static int copy(
            MongoTemplate mongoTemplate, Class<?> entityClass, String sourceWorldId, String targetWorldId) {
        return copy(mongoTemplate, entityClass, sourceWorldId, targetWorldId, copy -> {});
    }

    /**
     * @param adjust changes a copy before it is saved, e.g. references to other documents of the world
     * @return number of copied documents
     */
    public static int copy(
            MongoTemplate mongoTemplate,
            Class<?> entityClass,
            String sourceWorldId,
            String targetWorldId,
            Consumer<Document> adjust) {
        String collection = mongoTemplate.getCollectionName(entityClass);
        Query query = new Query(Criteria.where("worldId").is(sourceWorldId));
        Instant now = Instant.now();
        int count = 0;
        List<Document> batch = new ArrayList<>();
        try (Stream<Document> sources = mongoTemplate.stream(query, Document.class, collection)) {
            for (Document copy : (Iterable<Document>) sources::iterator) {
                copy.remove("_id");
                copy.put("worldId", targetWorldId);
                copy.put("createdAt", now);
                copy.put("updatedAt", now);
                adjust.accept(copy);
                batch.add(copy);
                count++;
                if (batch.size() == BATCH) {
                    mongoTemplate.insert(batch, collection);
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) {
            mongoTemplate.insert(batch, collection);
        }
        return count;
    }
}
