package de.mhus.nimbus.world.control.service.sync;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Orchestrator service for import/export operations.
 * Coordinates ResourceSyncType implementations and handles Git integration.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ResourceSyncService {

    /** Collection of the definitions in the generic storage. */
    public static final String COLLECTION_NAME = "externalResource";

    private static final List<String> ALL_TYPES = Arrays.asList(
            "asset",
            "backdrop",
            "blocktype",
            "item",
            "itemposition",
            "entity",
            "entitymodel",
            "model",
            "ground",
            "anything",
            "hexgrid",
            "document",
            "flat");

    private static final int MAX_SHOWN_FAILURES = 10;

    private final List<ResourceSyncType> syncTypes;
    private final GitHelper gitHelper;
    private final ExternalResourcePathValidator pathValidator;
    private final SyncManifestService manifestService;

    @Qualifier("syncYamlMapper")
    private final YAMLMapper yamlMapper;

    /**
     * Export world data to filesystem.
     *
     * @param worldId        World identifier
     * @param definition     Export configuration
     * @param force          Force export even if not changed
     * @param removeOvertaken Remove files that no longer exist in database
     * @return Export result
     */
    public ExportResult export(
            WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken) {
        log.info(
                "Starting export for world {} to path: {} force={} remove={}",
                worldId,
                definition.getLocalPath(),
                force,
                removeOvertaken);

        try {
            // Confine the caller-supplied path to the configured base directory, so it cannot
            // escape the sandbox (path-traversal guard). The definition keeps its own path:
            // callers store it again, and it has to stay valid when the base directory moves.
            Path dataPath = pathValidator.confine(definition.getLocalPath());

            // Initialize or clone repository if needed
            if (definition.isAutoGit()) {
                try {
                    gitHelper.initOrClone(definition);
                } catch (Exception e) {
                    log.warn("Git init/clone failed: {}", e.getMessage());
                }
            }

            // Git pull if enabled
            if (definition.isAutoGit()) {
                try {
                    gitHelper.pull(definition);
                } catch (Exception e) {
                    log.warn("Git pull failed, continuing with export: {}", e.getMessage());
                }
            }

            boolean sameVersion = manifestService.requireExportable(dataPath, definition, force, removeOvertaken);

            List<ResourceSyncType> types = resolveTypes(definition);

            // Export each type
            int totalExported = 0;
            int totalDeleted = 0;
            Map<String, Integer> exportedByType = new HashMap<>();
            Map<String, Integer> deletedByType = new HashMap<>();

            List<String> failures = new ArrayList<>();

            for (ResourceSyncType syncType : types) {
                String typeName = syncType.name();
                try {
                    log.info("Exporting type: {}", typeName);
                    ResourceSyncType.ExportResult typeResult =
                            syncType.export(dataPath, worldId, force, removeOvertaken);
                    exportedByType.put(typeName, typeResult.exported());
                    deletedByType.put(typeName, typeResult.deleted());
                    totalExported += typeResult.exported();
                    totalDeleted += typeResult.deleted();
                    failures.addAll(typeResult.failures());
                    log.info(
                            "Exported {} {} entities, deleted {} files",
                            typeResult.exported(),
                            typeName,
                            typeResult.deleted());
                } catch (Exception e) {
                    log.error("Failed to export type: " + typeName, e);
                    return ExportResult.failure("Failed to export " + typeName + ": " + e.getMessage());
                }
            }

            if (!failures.isEmpty() && !sameVersion) {
                // The directory keeps its version and must not be used until a complete export succeeded
                return ExportResult.incomplete(
                        totalExported, totalDeleted, exportedByType, deletedByType, describe(failures));
            }
            manifestService.write(dataPath);

            // Git commit and push if enabled
            if (definition.isAutoGit()) {
                try {
                    String message = String.format(
                            "Export world %s (%d exported, %d deleted)", worldId.getId(), totalExported, totalDeleted);
                    gitHelper.commitAndPush(definition, message);
                } catch (Exception e) {
                    log.error("Git commit/push failed: {}", dataPath, e);
                    String reason = failures.isEmpty() ? e.getMessage() : e.getMessage() + "; " + describe(failures);
                    return ExportResult.notPushed(totalExported, totalDeleted, exportedByType, deletedByType, reason);
                }
            }

            if (!failures.isEmpty()) {
                return ExportResult.incomplete(
                        totalExported, totalDeleted, exportedByType, deletedByType, describe(failures));
            }

            log.info("Export completed successfully: {} exported, {} deleted", totalExported, totalDeleted);
            return ExportResult.success(totalExported, totalDeleted, exportedByType, deletedByType);

        } catch (Exception e) {
            log.error("Export failed for world " + worldId, e);
            return ExportResult.failure("Export failed: " + e.getMessage());
        }
    }

    /**
     * Import world data from filesystem.
     *
     * @param worldId        World identifier
     * @param definition     Import configuration
     * @param force          Force import even if DB is newer
     * @param removeOvertaken Remove entities that no longer exist in filesystem
     * @return Import result
     */
    public ImportResult importData(
            WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken) {
        log.info(
                "Starting import for world {} from path: {} force={} remove={}",
                worldId,
                definition.getLocalPath(),
                force,
                removeOvertaken);

        try {
            // Confine the caller-supplied path to the configured base directory, so it cannot
            // escape the sandbox (path-traversal guard). The definition keeps its own path:
            // callers store it again, and it has to stay valid when the base directory moves.
            Path dataPath = pathValidator.confine(definition.getLocalPath());

            // Without the current files of the repository the import would bring back old data
            if (definition.isAutoGit()) {
                gitHelper.initOrClone(definition);
                gitHelper.pull(definition);
            }

            manifestService.requireImportable(dataPath);

            List<ResourceSyncType> types = resolveTypes(definition);

            // Import each type
            int totalImported = 0;
            int totalDeleted = 0;
            Map<String, Integer> importedByType = new HashMap<>();
            Map<String, Integer> deletedByType = new HashMap<>();

            List<String> failures = new ArrayList<>();

            for (ResourceSyncType syncType : types) {
                String typeName = syncType.name();
                try {
                    log.info("Importing type: {}", typeName);
                    ResourceSyncType.ImportResult typeResult =
                            syncType.importData(dataPath, worldId, definition, force, removeOvertaken);
                    importedByType.put(typeName, typeResult.imported());
                    deletedByType.put(typeName, typeResult.deleted());
                    totalImported += typeResult.imported();
                    totalDeleted += typeResult.deleted();
                    failures.addAll(typeResult.failures());
                    log.info(
                            "Imported {} {} entities, deleted {} entities",
                            typeResult.imported(),
                            typeName,
                            typeResult.deleted());

                } catch (Exception e) {
                    log.error("Failed to import type: " + typeName, e);
                    return ImportResult.failure("Failed to import " + typeName + ": " + e.getMessage());
                }
            }

            if (!failures.isEmpty()) {
                return ImportResult.incomplete(
                        totalImported, totalDeleted, importedByType, deletedByType, describe(failures));
            }

            log.info("Import completed successfully: {} imported, {} deleted", totalImported, totalDeleted);
            return ImportResult.success(totalImported, totalDeleted, importedByType, deletedByType);

        } catch (Exception e) {
            log.error("Import failed for world " + worldId, e);
            return ImportResult.failure("Import failed: " + e.getMessage());
        }
    }

    /**
     * The sync types of a definition, all if it has none.
     *
     * @throws IllegalArgumentException if a type is not known
     */
    private List<ResourceSyncType> resolveTypes(ExternalResourceDTO definition) {
        List<String> names =
                definition.getTypes() == null || definition.getTypes().isEmpty() ? ALL_TYPES : definition.getTypes();
        return names.stream()
                .map(name -> syncTypes.stream()
                        .filter(type -> type.name().equals(name))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Unknown type: " + name)))
                .toList();
    }

    private static String describe(List<String> failures) {
        String text = failures.size() + " failed, nothing was removed for their types: "
                + String.join("; ", failures.subList(0, Math.min(failures.size(), MAX_SHOWN_FAILURES)));
        return failures.size() > MAX_SHOWN_FAILURES ? text + "; ..." : text;
    }

    /**
     * Result of export operation.
     */
    public record ExportResult(
            boolean success,
            int entityCount,
            int deletedCount,
            Map<String, Integer> exportedByType,
            Map<String, Integer> deletedByType,
            String errorMessage,
            Instant timestamp) {
        public static ExportResult success(
                int entityCount,
                int deletedCount,
                Map<String, Integer> exportedByType,
                Map<String, Integer> deletedByType) {
            return new ExportResult(
                    true, entityCount, deletedCount, exportedByType, deletedByType, null, Instant.now());
        }

        /** The files are written, but they did not reach the remote repository. */
        public static ExportResult notPushed(
                int entityCount,
                int deletedCount,
                Map<String, Integer> exportedByType,
                Map<String, Integer> deletedByType,
                String reason) {
            return new ExportResult(
                    false,
                    entityCount,
                    deletedCount,
                    exportedByType,
                    deletedByType,
                    String.format(
                            "%d entities exported and %d files deleted locally, but git commit/push failed: %s",
                            entityCount, deletedCount, reason),
                    Instant.now());
        }

        /** Some documents are not exported. */
        public static ExportResult incomplete(
                int entityCount,
                int deletedCount,
                Map<String, Integer> exportedByType,
                Map<String, Integer> deletedByType,
                String reason) {
            return new ExportResult(
                    false,
                    entityCount,
                    deletedCount,
                    exportedByType,
                    deletedByType,
                    String.format("%d entities exported, but %s", entityCount, reason),
                    Instant.now());
        }

        public static ExportResult failure(String errorMessage) {
            return new ExportResult(false, 0, 0, Map.of(), Map.of(), errorMessage, Instant.now());
        }
    }

    /**
     * Result of import operation.
     */
    public record ImportResult(
            boolean success,
            int imported,
            int deleted,
            Map<String, Integer> importedByType,
            Map<String, Integer> deletedByType,
            String errorMessage,
            Instant timestamp) {
        public static ImportResult success(
                int imported, int deleted, Map<String, Integer> importedByType, Map<String, Integer> deletedByType) {
            return new ImportResult(true, imported, deleted, importedByType, deletedByType, null, Instant.now());
        }

        /** Some files are not imported. */
        public static ImportResult incomplete(
                int imported,
                int deleted,
                Map<String, Integer> importedByType,
                Map<String, Integer> deletedByType,
                String reason) {
            return new ImportResult(
                    false,
                    imported,
                    deleted,
                    importedByType,
                    deletedByType,
                    String.format("%d entities imported, but %s", imported, reason),
                    Instant.now());
        }

        public static ImportResult failure(String errorMessage) {
            return new ImportResult(false, 0, 0, Map.of(), Map.of(), errorMessage, Instant.now());
        }
    }
}
