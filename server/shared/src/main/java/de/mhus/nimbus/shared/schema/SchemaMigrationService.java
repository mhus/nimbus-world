package de.mhus.nimbus.shared.schema;

import de.mhus.nimbus.shared.database.DatabaseIdentityGuard;
import jakarta.annotation.PostConstruct;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.DependsOn;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/**
 * Brings the database to the version this build requires before the repository
 * layer starts, see {@code DatabaseGateOrderingPostProcessor}.
 *
 * <p>The required version is the highest id declared by the registered
 * {@link SchemaMigrationSource}s, the current version the highest id marked as
 * done in the database. A database without any marker is treated as new and
 * stamped without running migrations. A database that is newer than this build
 * fails the boot.
 *
 * <p>Pods booting at the same time are serialized by a lease. Old pods that are
 * still running are not handled: stop them before a migration that is not purely
 * additive.
 */
@Service(SchemaMigrationService.BEAN_NAME)
@EnableConfigurationProperties(SchemaMigrationProperties.class)
@DependsOn(DatabaseIdentityGuard.BEAN_NAME)
@Slf4j
public class SchemaMigrationService {

    public static final String BEAN_NAME = "schemaMigrationService";

    private static final Pattern ID_FORMAT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{3}");

    private final MongoTemplate mongoTemplate;
    private final SchemaMigrationLockStore lockStore;
    private final SchemaMigrationProperties properties;
    private final TreeMap<String, SchemaMigrationSource.Registered> migrations;
    private final String ownerId = resolveOwnerId();

    public SchemaMigrationService(
            MongoTemplate mongoTemplate,
            SchemaMigrationLockStore lockStore,
            SchemaMigrationProperties properties,
            List<SchemaMigrationSource> sources) {
        this.mongoTemplate = mongoTemplate;
        this.lockStore = lockStore;
        this.properties = properties;
        this.migrations = index(sources);
    }

    private static TreeMap<String, SchemaMigrationSource.Registered> index(List<SchemaMigrationSource> sources) {
        if (sources.isEmpty()) {
            throw new SchemaMigrationException("No SchemaMigrationSource registered. Refusing to treat an "
                    + "unmigrated database as up to date.");
        }
        TreeMap<String, SchemaMigrationSource.Registered> byId = new TreeMap<>();
        for (SchemaMigrationSource source : sources) {
            if (source.migrations().isEmpty()) {
                throw new SchemaMigrationException(
                        "Schema migration source '" + source.sourceName() + "' declares no migrations");
            }
            for (SchemaMigrationSource.Registered entry : source.migrations()) {
                if (!ID_FORMAT.matcher(entry.id()).matches()) {
                    throw new SchemaMigrationException(
                            "Schema migration id '" + entry.id() + "' is not of the form YYYY-MM-DD_NNN");
                }
                if (byId.put(entry.id(), entry) != null) {
                    throw new SchemaMigrationException("Duplicate schema migration id '" + entry.id() + "'");
                }
            }
        }
        return byId;
    }

    @PostConstruct
    void migrateOnBoot() {
        if (!properties.isMigrateOnBoot()) {
            verifyWithoutMigrating();
            return;
        }
        SchemaMigrationReport report = runPending();
        log.info(
                "Database schema version '{}' (applied: {}, baselined: {}, by other pod: {})",
                report.version(),
                report.applied(),
                report.baselined(),
                report.appliedByOtherPod());
    }

    /** Migration on boot is disabled: a newer database is still refused. */
    private void verifyWithoutMigrating() {
        Map<String, SchemaMigrationDocument> markers = loadMarkers();
        refuseNewerDatabase(markers);
        log.warn(
                "Schema migration on boot is disabled, database at version '{}', not applied: {}",
                currentVersion(markers),
                pendingAbove(currentVersion(markers)));
    }

    /** The version this build requires. */
    public String requiredVersion() {
        return migrations.lastKey();
    }

    /** The version of the database, empty if it has never been marked. */
    public String databaseVersion() {
        return currentVersion(loadMarkers());
    }

    /** Version of data written before versions were recorded. */
    public String baselineVersion() {
        return migrations.firstKey();
    }

    /**
     * Applies all migrations above the database version.
     *
     * @throws SchemaMigrationException if the database cannot be brought to the
     *         required version
     */
    public SchemaMigrationReport runPending() {
        Map<String, SchemaMigrationDocument> markers = loadMarkers();
        if (markers.isEmpty()) {
            return baseline();
        }
        refuseNewerDatabase(markers);
        String current = currentVersion(markers);
        warnAboutSkipped(markers, current);

        List<String> pending = pendingAbove(current);
        if (pending.isEmpty()) {
            return new SchemaMigrationReport(List.of(), current, false, false);
        }
        log.info("Database at schema version '{}', pending migrations: {}", current, pending);
        return runLocked(pending);
    }

    private SchemaMigrationReport baseline() {
        List<String> mustRun = migrations.values().stream()
                .filter(SchemaMigrationSource.Registered::runOnBaseline)
                .map(SchemaMigrationSource.Registered::id)
                .toList();
        List<String> applied = List.of();
        boolean byOtherPod = false;
        if (!mustRun.isEmpty()) {
            // run before stamping, otherwise they count as already covered
            SchemaMigrationReport ran = runLocked(mustRun);
            applied = ran.applied();
            byOtherPod = ran.appliedByOtherPod();
        }
        for (String id : migrations.keySet()) {
            if (!mustRun.contains(id)) {
                writeMarker(id, SchemaMigrationState.BASELINED, 0L, null);
            }
        }
        log.warn("No schema marker found: database is treated as new and set to version '{}'", requiredVersion());
        return new SchemaMigrationReport(applied, requiredVersion(), byOtherPod, true);
    }

    private SchemaMigrationReport runLocked(List<String> pending) {
        Instant deadline = Instant.now().plus(properties.getLockWait());
        while (true) {
            Instant now = Instant.now();
            if (lockStore.tryAcquire(ownerId, now, now.plus(properties.getLockTtl()))) {
                try {
                    return applyAll(pending);
                } finally {
                    lockStore.release(ownerId);
                }
            }
            String current = databaseVersion();
            if (pendingAbove(current).isEmpty()) {
                return new SchemaMigrationReport(List.of(), current, true, false);
            }
            if (!Instant.now().isBefore(deadline)) {
                throw new SchemaMigrationException("Timed out waiting for the schema migration lock, database "
                        + "still at version '" + current + "'");
            }
            sleep(properties.getLockPollInterval().toMillis());
        }
    }

    private SchemaMigrationReport applyAll(List<String> planned) {
        // read again under the lock, another pod may have done part of the work
        String current = databaseVersion();
        List<String> applied = new ArrayList<>();
        for (String id : planned) {
            if (id.compareTo(current) <= 0) {
                continue;
            }
            if (!applied.isEmpty() && !lockStore.renew(ownerId, Instant.now().plus(properties.getLockTtl()))) {
                throw new SchemaMigrationException("Lost the schema migration lock, raise nimbus.schema.lock-ttl");
            }
            apply(id);
            applied.add(id);
            current = id;
        }
        return new SchemaMigrationReport(List.copyOf(applied), current, false, false);
    }

    private void apply(String id) {
        Class<? extends SchemaMigration> type = migrations.get(id).type();
        log.info("Schema migration '{}' starting ({})", id, type.getSimpleName());
        long started = System.currentTimeMillis();
        try {
            type.getDeclaredConstructor().newInstance().up(new SchemaMigrationContext(mongoTemplate, id, ownerId));
        } catch (ReflectiveOperationException | RuntimeException e) {
            try {
                writeMarker(id, SchemaMigrationState.FAILED, System.currentTimeMillis() - started, e.toString());
            } catch (RuntimeException markerFailure) {
                log.error("Could not write the FAILED marker of schema migration '{}'", id, markerFailure);
            }
            throw new SchemaMigrationException("Schema migration '" + id + "' failed", e);
        }
        long duration = System.currentTimeMillis() - started;
        writeMarker(id, SchemaMigrationState.APPLIED, duration, null);
        log.info("Schema migration '{}' applied in {} ms", id, duration);
    }

    private Map<String, SchemaMigrationDocument> loadMarkers() {
        Map<String, SchemaMigrationDocument> byId = new LinkedHashMap<>();
        for (SchemaMigrationDocument doc : mongoTemplate.findAll(SchemaMigrationDocument.class)) {
            byId.put(doc.getId(), doc);
        }
        return byId;
    }

    private static String currentVersion(Map<String, SchemaMigrationDocument> markers) {
        return markers.values().stream()
                .filter(SchemaMigrationService::isDone)
                .map(SchemaMigrationDocument::getId)
                .max(String::compareTo)
                .orElse("");
    }

    private List<String> pendingAbove(String current) {
        return migrations.keySet().stream()
                .filter(id -> id.compareTo(current) > 0)
                .toList();
    }

    private static boolean isDone(SchemaMigrationDocument marker) {
        return marker != null
                && (marker.getStatus() == SchemaMigrationState.APPLIED
                        || marker.getStatus() == SchemaMigrationState.BASELINED);
    }

    private void refuseNewerDatabase(Map<String, SchemaMigrationDocument> markers) {
        List<String> unknown = markers.values().stream()
                .filter(SchemaMigrationService::isDone)
                .map(SchemaMigrationDocument::getId)
                .filter(id -> !migrations.containsKey(id))
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new SchemaMigrationException("The database has migrations this build does not know: " + unknown
                    + ". It was migrated by a newer build; refusing to start.");
        }
    }

    private void warnAboutSkipped(Map<String, SchemaMigrationDocument> markers, String current) {
        List<String> skipped = migrations.keySet().stream()
                .filter(id -> id.compareTo(current) <= 0)
                .filter(id -> !isDone(markers.get(id)))
                .toList();
        if (!skipped.isEmpty()) {
            log.warn(
                    "Schema migrations below the database version '{}' were never applied and will not run: {}",
                    current,
                    skipped);
        }
    }

    private void writeMarker(String id, SchemaMigrationState state, long durationMs, String error) {
        mongoTemplate.save(SchemaMigrationDocument.builder()
                .id(id)
                .status(state)
                .migrationClass(migrations.get(id).type().getName())
                .appliedAt(Instant.now())
                .appliedByPod(ownerId)
                .durationMs(durationMs)
                .error(error)
                .build());
    }

    private static String resolveOwnerId() {
        String host = System.getenv("HOSTNAME");
        if (StringUtils.isBlank(host)) {
            try {
                host = InetAddress.getLocalHost().getHostName();
            } catch (UnknownHostException e) {
                host = "unknown";
            }
        }
        return host + "/" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.max(1L, millis));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SchemaMigrationException("Interrupted while waiting for the schema migration lock", e);
        }
    }
}
