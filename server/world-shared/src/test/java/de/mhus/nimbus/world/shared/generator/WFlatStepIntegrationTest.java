package de.mhus.nimbus.world.shared.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import tools.jackson.databind.ObjectMapper;

/** States are stored as JSON, so they go through a real database. */
@DataMongoTest
@Testcontainers
@Import(WFlatStepIntegrationTest.TestConfig.class)
class WFlatStepIntegrationTest {

    private static final String WORLD = "earth:town";
    private static final String LAYER = "town-data";

    @Configuration
    @EnableAutoConfiguration
    @EnableMongoRepositories(basePackageClasses = WFlatRepository.class)
    @Import({WFlatService.class, WFlatStepService.class, ObjectMapper.class})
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
    private WFlatService flatService;

    @Autowired
    private WFlatStepService stepService;

    @BeforeEach
    void setUp() {
        mongoTemplate.getDb().drop();
    }

    @Test
    void undoesStepsBackToTheFirstState() {
        WFlat flat = createFlat("edit_0_1_0");
        change(flat, "first", 200, "n:s");
        flat.setExtraBlock(1, 201, 1, "n:w");
        flat.setGroup(1, 1, "road");
        change(flat, "second", 10, "x:lava");

        assertThat(stepService.findSteps(flat))
                .extracting(WFlatStepService.Step::title)
                .containsExactly("second", "first");

        assertThat(stepService.undo(flat)).get().extracting("title").isEqualTo("second");
        assertThat(flat.getLevel(1, 1)).isEqualTo(200);
        assertThat(flat.getColumnMaterial(1, 1).getBlockDef()).isEqualTo("n:s");
        assertThat(flat.getExtraBlock(1, 201, 1)).isEqualTo("n:w");
        assertThat(flat.getGroup(1, 1)).isEqualTo("road");

        assertThat(stepService.undo(flat)).isPresent();
        assertThat(flat.getLevel(1, 1)).isEqualTo(60);
        assertThat(flat.getColumn(1, 1)).isZero();
        assertThat(flat.getExtraBlocks()).isEmpty();
        assertThat(stepService.undo(flat)).isEmpty();
    }

    @Test
    void keepsALimitedNumberOfStepsAndNoneOfADeletedFlat() {
        WFlat flat = createFlat("edit_0_1_0");
        WFlat other = createFlat("edit_0_2_0");
        change(other, "other", 1, "n:s");
        for (int i = 0; i <= WFlatStepService.MAX_STEPS_PER_FLAT; i++) {
            change(flat, "step " + i, i, "n:s");
        }

        assertThat(stepService.findSteps(flat))
                .hasSize(WFlatStepService.MAX_STEPS_PER_FLAT)
                .first()
                .extracting(WFlatStepService.Step::title)
                .isEqualTo("step " + WFlatStepService.MAX_STEPS_PER_FLAT);

        flatService.delete(WORLD, flat.getFlatId());
        assertThat(stepService.findSteps(flat)).isEmpty();
        assertThat(stepService.findSteps(other)).hasSize(1);

        flatService.deleteByWorldId(WORLD);
        assertThat(stepService.findSteps(other)).isEmpty();
    }

    @Test
    void addsMaterialsOnlyForNewBlocks() {
        WFlat flat = createFlat("edit_0_1_0");
        flat.setMaterial(
                3, WFlat.MaterialDefinition.builder().blockDef("n:s@s:default").build());

        assertThat(flat.resolveMaterial("n:s")).isEqualTo(3);
        assertThat(flat.resolveMaterial("3")).isEqualTo(3);
        int added = flat.resolveMaterial("x:lava");
        assertThat(flat.resolveMaterial("x:lava")).isEqualTo(added).isNotEqualTo(3);
        assertThat(flat.getMaterial(added).getBlockDef()).isEqualTo("x:lava");
        assertThatThrownBy(() -> flat.resolveMaterial("99")).hasMessageContaining("99");
    }

    private WFlat createFlat(String flatId) {
        WFlat flat = WFlat.builder()
                .worldId(WORLD)
                .layerDataId(LAYER)
                .flatId(flatId)
                .borderProtected(false)
                .build();
        flat.initWithSize(4, 4);
        flat.setLevel(1, 1, 60);
        return flatService.create(flat);
    }

    private void change(WFlat flat, String title, int level, String block) {
        WFlatState before = flat.state();
        flat.setLevel(1, 1, level);
        flat.setColumn(1, 1, flat.resolveMaterial(block));
        stepService.record(flat, title, before);
    }
}
