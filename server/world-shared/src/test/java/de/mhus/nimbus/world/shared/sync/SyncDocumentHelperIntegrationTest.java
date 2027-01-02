package de.mhus.nimbus.world.shared.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataMongoTest
@Testcontainers
@Import(SyncDocumentHelperIntegrationTest.TestConfig.class)
class SyncDocumentHelperIntegrationTest {

    private static final String WORLD = "test:world";

    @Configuration
    @EnableAutoConfiguration
    static class TestConfig {}

    @Container
    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0").withExposedPorts(27017);

    @DynamicPropertySource
    static void setProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", mongoDBContainer::getReplicaSetUrl);
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void setUp() {
        for (Class<?> type : List.of(WBlockType.class, WHexGrid.class)) {
            mongoTemplate.remove(new Query(), type);
        }
    }

    @Test
    void replacesOnlyTheDocumentWithTheSameKey() {
        Document stone = upsertBlock("stone", 1);
        Document wood = upsertBlock("wood", 2);

        Document replaced = upsertBlock("stone", 3);

        assertThat(replaced.get("_id")).isEqualTo(stone.get("_id")).isNotEqualTo(wood.get("_id"));
        assertThat(SyncDocumentHelper.export(mongoTemplate, WBlockType.class, WORLD))
                .extracting(doc -> doc.get("name"), doc -> doc.get("value"))
                .containsExactlyInAnyOrder(tuple("stone", 3), tuple("wood", 2));
    }

    @Test
    void documentsWithoutKeyAreRefused() {
        upsertBlock("stone", 1);

        assertThatThrownBy(() -> SyncDocumentHelper.upsert(
                        mongoTemplate, WBlockType.class, new Document("worldId", WORLD), "worldId", "name"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name");
    }

    @Test
    void variantsOfOtherEpochsAreKept() {
        upsertHex("first", 0);
        upsertHex("second", 1);
        upsertHex("third", 2);

        upsertHex("new second", 1);

        assertThat(hexes())
                .containsExactlyInAnyOrder(
                        tuple("first", List.of(0)), tuple("new second", List.of(1)), tuple("third", List.of(2)));
    }

    @Test
    void splittingAVariantKeepsItInTheOtherEpochs() {
        upsertHex("both", 0, 1);

        upsertHex("base", 0);

        assertThat(hexes()).containsExactlyInAnyOrder(tuple("base", List.of(0)), tuple("both", List.of(1)));
    }

    @Test
    void joiningVariantsReplacesThem() {
        upsertHex("first", 0);
        upsertHex("second", 1);

        upsertHex("joined", 0, 1);

        assertThat(hexes()).containsExactly(tuple("joined", List.of(0, 1)));
    }

    private Document upsertBlock(String name, int value) {
        return SyncDocumentHelper.upsert(
                mongoTemplate,
                WBlockType.class,
                new Document("worldId", WORLD).append("name", name).append("value", value),
                "worldId",
                "name");
    }

    private void upsertHex(String title, Integer... epochs) {
        SyncDocumentHelper.upsertInEpochs(
                mongoTemplate,
                WHexGrid.class,
                new Document("worldId", WORLD)
                        .append("position", "0;0")
                        .append("title", title)
                        .append("epoches", List.of(epochs)),
                "worldId",
                "position");
    }

    private List<org.assertj.core.groups.Tuple> hexes() {
        return SyncDocumentHelper.export(mongoTemplate, WHexGrid.class, WORLD).stream()
                .map(doc -> tuple(doc.get("title"), doc.get("epoches")))
                .toList();
    }
}
