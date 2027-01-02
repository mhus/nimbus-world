package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.test.autoconfigure.DataMongoTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataMongoTest
@Testcontainers
@Import(DirtyChunkIntegrationTest.TestConfig.class)
class DirtyChunkIntegrationTest {

    private static final String WORLD = "earth:town";

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = WDirtyChunkRepository.class)
    @Import(WDirtyChunkService.class)
    static class TestConfig {}

    @Container
    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0").withExposedPorts(27017);

    @DynamicPropertySource
    static void setProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", mongoDBContainer::getReplicaSetUrl);
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private WDirtyChunkService service;

    @BeforeEach
    void setUp() {
        mongoTemplate.getDb().drop();
    }

    @Test
    void aRenderedChunkIsNotDirtyAnyMore() {
        service.markChunkDirty(WORLD, "0:0", "edited");
        service.markChunkDirty(WORLD, "1:0", "edited");

        service.clearDirtyChunk(find("0:0"));

        assertThat(service.isDirty(WORLD, "0:0")).isFalse();
        assertThat(service.isDirty(WORLD, "1:0")).isTrue();
    }

    @Test
    void aChunkMarkedAgainWhileItIsRenderedStaysDirty() {
        service.markChunkDirty(WORLD, "0:0", "edited");
        service.markChunksDirty(WORLD, List.of("1:0"), "edited");
        WDirtyChunk first = find("0:0");
        WDirtyChunk second = find("1:0");

        service.markChunksDirty(WORLD, List.of("0:0"), "edited again");
        service.markChunkDirty(WORLD, "1:0", "edited again");
        service.clearDirtyChunk(first);
        service.clearDirtyChunk(second);

        assertThat(service.countDirtyChunks(WORLD)).isEqualTo(2);
        assertThat(find("0:0").getReason()).isEqualTo("edited again");
    }

    @Test
    void markersFromBeforeThereWereMarksCanBeCleared() {
        mongoTemplate.save(WDirtyChunk.builder().worldId(WORLD).chunkKey("0:0").build());

        service.clearDirtyChunk(find("0:0"));

        assertThat(service.isDirty(WORLD, "0:0")).isFalse();
    }

    private WDirtyChunk find(String chunkKey) {
        return service.getDirtyChunks(WORLD, 10).stream()
                .filter(chunk -> chunkKey.equals(chunk.getChunkKey()))
                .findFirst()
                .orElseThrow();
    }
}
