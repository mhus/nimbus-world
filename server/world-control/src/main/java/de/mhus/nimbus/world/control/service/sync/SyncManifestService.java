package de.mhus.nimbus.world.control.service.sync;

import de.mhus.nimbus.shared.schema.SchemaMigrationService;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.apache.commons.lang3.Strings;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Keeps files of different database schema versions apart. Migrations work on the
 * database, therefore files are only exchanged with a database of the same version.
 * Directories without a manifest are of the baseline version.
 */
@Service
public class SyncManifestService {

    static final String MANIFEST_FILE = "nimbus-manifest.yaml";

    private final SchemaMigrationService migrationService;
    private final YAMLMapper yamlMapper;

    public SyncManifestService(
            SchemaMigrationService migrationService, @Qualifier("syncYamlMapper") YAMLMapper yamlMapper) {
        this.migrationService = migrationService;
        this.yamlMapper = yamlMapper;
    }

    /** Fails if the files do not match the version of the database. */
    public void requireImportable(Path dataPath) throws IOException {
        String files = version(dataPath);
        String database = migrationService.databaseVersion();
        if (!Strings.CS.equals(files, database)) {
            throw new IllegalStateException("Files have schema version " + files + " but the database has " + database);
        }
    }

    /**
     * Fails if an export would mix versions. A directory of another version is only
     * accepted for a forced export of all types which also removes overtaken files.
     *
     * @return true if the directory is empty or of the version of the database
     */
    public boolean requireExportable(
            Path dataPath, ExternalResourceDTO definition, boolean force, boolean removeOvertaken) throws IOException {
        if (!hasContent(dataPath)) {
            return true;
        }
        boolean complete = force
                && removeOvertaken
                && (definition.getTypes() == null || definition.getTypes().isEmpty());
        String files = version(dataPath);
        String database = migrationService.databaseVersion();
        boolean sameVersion = Strings.CS.equals(files, database);
        if (!complete && !sameVersion) {
            throw new IllegalStateException("Directory has schema version " + files + " but the database has "
                    + database + ". Export all types with force and remove, or use an empty directory.");
        }
        return sameVersion;
    }

    /** Records the database version in the directory. */
    public void write(Path dataPath) throws IOException {
        Files.createDirectories(dataPath);
        SyncManifest manifest = SyncManifest.builder()
                .schemaVersion(migrationService.databaseVersion())
                .build();
        yamlMapper.writeValue(dataPath.resolve(MANIFEST_FILE).toFile(), manifest);
    }

    private String version(Path dataPath) throws IOException {
        Path file = dataPath.resolve(MANIFEST_FILE);
        if (!Files.exists(file)) {
            return migrationService.baselineVersion();
        }
        return yamlMapper.readValue(file.toFile(), SyncManifest.class).getSchemaVersion();
    }

    private boolean hasContent(Path dataPath) throws IOException {
        if (!Files.isDirectory(dataPath)) {
            return false;
        }
        try (Stream<Path> entries = Files.list(dataPath)) {
            return entries.anyMatch(entry -> !entry.getFileName().toString().startsWith("."));
        }
    }
}
