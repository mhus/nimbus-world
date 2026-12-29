package de.mhus.nimbus.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import de.mhus.nimbus.shared.database.DatabaseGateOrderingPostProcessor;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;

@Testcontainers
class SchemaMigrationServiceTest {

    private static final List<String> RUNS = new ArrayList<>();

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");

    private static MongoClient client;
    private static MongoTemplate mongoTemplate;

    public static class First implements SchemaMigration {
        @Override
        public void up(SchemaMigrationContext context) {
            RUNS.add(context.migrationId());
        }
    }

    public static class Failing implements SchemaMigration {
        @Override
        public void up(SchemaMigrationContext context) {
            throw new IllegalStateException("broken");
        }
    }

    @BeforeAll
    static void connect() {
        client = MongoClients.create(MONGO.getReplicaSetUrl());
        mongoTemplate = new MongoTemplate(client, "schema_test");
    }

    @AfterAll
    static void disconnect() {
        client.close();
    }

    @BeforeEach
    void clean() {
        mongoTemplate.getDb().drop();
        RUNS.clear();
    }

    private static SchemaMigrationService service(SchemaMigrationSource.Registered... entries) {
        SchemaMigrationProperties properties = new SchemaMigrationProperties();
        properties.setLockWait(Duration.ofMillis(200));
        properties.setLockPollInterval(Duration.ofMillis(20));
        return service(properties, entries);
    }

    private static SchemaMigrationService service(
            SchemaMigrationProperties properties, SchemaMigrationSource.Registered... entries) {
        SchemaMigrationSource source = () -> List.of(entries);
        return new SchemaMigrationService(
                mongoTemplate, new SchemaMigrationLockStore(mongoTemplate), properties, List.of(source));
    }

    private static SchemaMigrationSource.Registered entry(String id, Class<? extends SchemaMigration> type) {
        return new SchemaMigrationSource.Registered(id, type);
    }

    @Test
    void newDatabaseIsBaselinedWithoutRunning() {
        SchemaMigrationService service = service(entry("2026-01-01_001", First.class));

        SchemaMigrationReport report = service.runPending();

        assertThat(report.baselined()).isTrue();
        assertThat(service.databaseVersion()).isEqualTo("2026-01-01_001");
        assertThat(RUNS).isEmpty();
    }

    @Test
    void runOnBaselineRunsOnNewDatabase() {
        service(new SchemaMigrationSource.Registered("2026-01-01_001", First.class, true))
                .runPending();

        assertThat(RUNS).containsExactly("2026-01-01_001");
    }

    @Test
    void pendingMigrationRunsOnce() {
        service(entry("2026-01-01_001", BaselineAnchorMigration.class)).runPending();
        SchemaMigrationService next =
                service(entry("2026-01-01_001", BaselineAnchorMigration.class), entry("2026-02-01_001", First.class));

        next.runPending();
        next.runPending();

        assertThat(RUNS).containsExactly("2026-02-01_001");
        assertThat(next.databaseVersion()).isEqualTo("2026-02-01_001");
    }

    @Test
    void failedMigrationKeepsVersionAndReleasesLock() {
        service(entry("2026-01-01_001", BaselineAnchorMigration.class)).runPending();
        SchemaMigrationService next =
                service(entry("2026-01-01_001", BaselineAnchorMigration.class), entry("2026-02-01_001", Failing.class));

        assertThatThrownBy(next::runPending).isInstanceOf(SchemaMigrationException.class);
        assertThatThrownBy(next::runPending).hasMessageContaining("failed");

        assertThat(next.databaseVersion()).isEqualTo("2026-01-01_001");
    }

    @Test
    void newerDatabaseIsRefused() {
        service(entry("2026-01-01_001", BaselineAnchorMigration.class), entry("2026-02-01_001", First.class))
                .runPending();
        SchemaMigrationService older = service(entry("2026-01-01_001", BaselineAnchorMigration.class));

        assertThatThrownBy(older::runPending).hasMessageContaining("newer build");
    }

    @Test
    void disabledMigrationRunsNothingButStillRefusesNewerDatabase() {
        service(entry("2026-01-01_001", BaselineAnchorMigration.class)).runPending();
        SchemaMigrationProperties disabled = new SchemaMigrationProperties();
        disabled.setMigrateOnBoot(false);

        service(disabled, entry("2026-01-01_001", BaselineAnchorMigration.class), entry("2026-02-01_001", First.class))
                .migrateOnBoot();
        assertThat(RUNS).isEmpty();

        service(entry("2026-01-01_001", BaselineAnchorMigration.class), entry("2026-02-01_001", First.class))
                .runPending();
        SchemaMigrationService older = service(disabled, entry("2026-01-01_001", BaselineAnchorMigration.class));

        assertThatThrownBy(older::migrateOnBoot).hasMessageContaining("newer build");
    }

    @Test
    void foreignLockLeadsToTimeout() {
        service(entry("2026-01-01_001", BaselineAnchorMigration.class)).runPending();
        new SchemaMigrationLockStore(mongoTemplate)
                .tryAcquire("other", Instant.now(), Instant.now().plusSeconds(60));
        SchemaMigrationService next =
                service(entry("2026-01-01_001", BaselineAnchorMigration.class), entry("2026-02-01_001", First.class));

        assertThatThrownBy(next::runPending).hasMessageContaining("Timed out");
        assertThat(RUNS).isEmpty();
    }

    @Test
    void invalidListsAreRefused() {
        assertThatThrownBy(() -> service()).isInstanceOf(SchemaMigrationException.class);
        assertThatThrownBy(() -> service(entry("1", First.class))).hasMessageContaining("YYYY-MM-DD_NNN");
        assertThatThrownBy(() -> service(entry("2026-01-01_001", First.class), entry("2026-01-01_001", First.class)))
                .hasMessageContaining("Duplicate");
    }

    @Test
    void repositoriesWaitForTheGates() {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerBeanDefinition(
                SchemaMigrationService.BEAN_NAME, new RootBeanDefinition(SchemaMigrationService.class));
        RootBeanDefinition repository = new RootBeanDefinition();
        repository.setBeanClassName("org.springframework.data.mongodb.repository.support.MongoRepositoryFactoryBean");
        factory.registerBeanDefinition("repository", repository);

        new DatabaseGateOrderingPostProcessor().postProcessBeanFactory(factory);

        assertThat(repository.getDependsOn()).containsExactly(SchemaMigrationService.BEAN_NAME);
    }
}
