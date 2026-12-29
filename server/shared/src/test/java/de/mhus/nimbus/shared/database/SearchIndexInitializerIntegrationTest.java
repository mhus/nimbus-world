package de.mhus.nimbus.shared.database;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Creates the declared indexes in a real MongoDB.
 */
@DataMongoTest
@Testcontainers
@Import({SearchIndexInitializerIntegrationTest.TestConfig.class, SearchIndexInitializer.class})
class SearchIndexInitializerIntegrationTest {

    private static final String COLLECTION = "indexed_things";

    @Configuration
    @EnableAutoConfiguration
    static class TestConfig {}

    @org.springframework.data.mongodb.core.mapping.Document(collection = COLLECTION)
    @CompoundIndex(name = "world_name_idx", def = "{ 'worldId': 1, 'name': -1 }", unique = true)
    @CompoundIndex(name = "title_twice_idx", def = "{ 'title': 1 }")
    record Thing(
            @Id String id,
            @Indexed String worldId,
            String name,
            @Indexed String title,
            @Indexed(expireAfterSeconds = 0) Instant expiresAt) {}

    @Container
    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0").withExposedPorts(27017);

    @DynamicPropertySource
    static void setProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", mongoDBContainer::getReplicaSetUrl);
    }

    @Autowired
    private SearchIndexInitializer initializer;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void clear() {
        mongoTemplate.dropCollection(COLLECTION);
        mongoTemplate.getConverter().getMappingContext().getPersistentEntity(Thing.class);
    }

    @Test
    void createsEachIndexOnce() {
        assertThat(initializer.createMissingIndexes()).isPositive();

        assertThat(indexes())
                .extracting(index -> index.get("key", Document.class).keySet().toString())
                .containsExactlyInAnyOrder("[_id]", "[worldId, name]", "[title]", "[worldId]");
        assertThat(initializer.createMissingIndexes()).isZero();
    }

    @Test
    void duplicatesDoNotPreventAnIndex() {
        mongoTemplate.insert(new Thing("1", "w", "same", "a", null));
        mongoTemplate.insert(new Thing("2", "w", "same", "b", null));

        initializer.createMissingIndexes();

        assertThat(indexes()).noneMatch(index -> index.getBoolean("unique", false));
        mongoTemplate.insert(new Thing("3", "w", "same", "c", null));
    }

    @Test
    void doesNotLetDocumentsExpire() {
        initializer.createMissingIndexes();

        assertThat(indexes()).noneMatch(index -> index.containsKey("expireAfterSeconds"));
    }

    private List<Document> indexes() {
        return mongoTemplate.getCollection(COLLECTION).listIndexes().into(new ArrayList<>());
    }
}
