package de.mhus.nimbus.shared.database;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.CompoundIndexDefinition;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoPersistentEntity;
import org.springframework.stereotype.Component;

/**
 * Creates the indexes declared at the entities with {@code @Indexed} and {@code @CompoundIndex}.
 * Without them every access reads the whole collection, e.g. each texture all of storage_data.
 *
 * The automatic index creation of Spring Data stays disabled. It runs before the application
 * starts and also enforces {@code unique} and {@code expireAfterSeconds}: existing duplicates
 * would keep the pod from starting and documents would vanish. Here an index only makes
 * searching faster. Unique ones are created without the constraint, expiring ones are left out.
 * A constraint that the business logic depends on needs an initializer of its own.
 *
 * Runs in the background, because an index for a big collection takes a while. Several pods may
 * do it at the same time, creating an existing index does nothing.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SearchIndexInitializer {

    private static final String EXPIRE = "expireAfterSeconds";
    private static final String NAME = "name";

    private final MongoTemplate mongoTemplate;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Thread.ofVirtual().name("search-index-initializer").start(this::createMissingIndexes);
    }

    /**
     * Create the declared indexes of all known entities that do not exist yet.
     *
     * @return number of created indexes
     */
    public int createMissingIndexes() {
        var mappingContext = mongoTemplate.getConverter().getMappingContext();
        IndexResolver resolver = IndexResolver.create(mappingContext);
        int created = 0;
        for (MongoPersistentEntity<?> entity : mappingContext.getPersistentEntities()) {
            if (entity.isAnnotationPresent(org.springframework.data.mongodb.core.mapping.Document.class)) {
                created += createMissingIndexes(resolver, entity);
            }
        }
        if (created > 0) {
            log.info("Created {} search indexes", created);
        }
        return created;
    }

    private int createMissingIndexes(IndexResolver resolver, MongoPersistentEntity<?> entity) {
        String collection = entity.getCollection();
        int created = 0;
        try {
            Set<String> existing = existingKeys(collection);
            for (IndexDefinition declared : resolver.resolveIndexFor(entity.getTypeInformation())) {
                if (declared.getIndexOptions().containsKey(EXPIRE) || !existing.add(keyOf(declared.getIndexKeys()))) {
                    continue;
                }
                if (createIndex(collection, declared)) {
                    created++;
                }
            }
        } catch (RuntimeException e) {
            log.error("Could not read the indexes of {}, searching it stays slow", collection, e);
        }
        return created;
    }

    private boolean createIndex(String collection, IndexDefinition declared) {
        String name = declared.getIndexOptions().getString(NAME);
        try {
            CompoundIndexDefinition index = new CompoundIndexDefinition(declared.getIndexKeys());
            if (name != null) {
                index.named(name);
            }
            long start = System.currentTimeMillis();
            mongoTemplate.indexOps(collection).createIndex(index);
            log.info("Created index {} on {} in {} ms", name, collection, System.currentTimeMillis() - start);
            return true;
        } catch (RuntimeException e) {
            // Only slow without it, no reason to stop the application
            log.error("Could not create index {} on {}, searching it stays slow", name, collection, e);
            return false;
        }
    }

    private Set<String> existingKeys(String collection) {
        Set<String> result = new HashSet<>();
        for (Document index : mongoTemplate.getCollection(collection).listIndexes()) {
            // A partial index does not help for the other documents
            if (!index.containsKey("partialFilterExpression")) {
                result.add(keyOf(index.get("key", Document.class)));
            }
        }
        return result;
    }

    /** Fields with their direction in order, independent of the type of the number */
    private static String keyOf(Document keys) {
        return keys.entrySet().stream()
                .map(entry -> entry.getKey() + ":"
                        + (entry.getValue() instanceof Number number ? number.intValue() : entry.getValue()))
                .collect(Collectors.joining(","));
    }
}
