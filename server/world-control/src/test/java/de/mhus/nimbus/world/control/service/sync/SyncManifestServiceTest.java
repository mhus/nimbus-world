package de.mhus.nimbus.world.control.service.sync;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.schema.SchemaMigrationService;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.dataformat.yaml.YAMLMapper;

class SyncManifestServiceTest {

    @TempDir
    Path directory;

    private final SchemaMigrationService migrationService = mock(SchemaMigrationService.class);
    private final SyncManifestService service =
            new SyncManifestService(migrationService, YAMLMapper.builder().build());
    private final ExternalResourceDTO definition = new ExternalResourceDTO();

    @BeforeEach
    void versions() {
        when(migrationService.baselineVersion()).thenReturn("2026-01-01_001");
        when(migrationService.databaseVersion()).thenReturn("2026-01-01_001");
    }

    @Test
    void directoryWithoutManifestIsBaseline() {
        assertThatCode(() -> service.requireImportable(directory)).doesNotThrowAnyException();

        when(migrationService.databaseVersion()).thenReturn("2026-02-01_001");

        assertThatThrownBy(() -> service.requireImportable(directory)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void writtenManifestIsImportableByTheSameVersion() throws IOException {
        when(migrationService.databaseVersion()).thenReturn("2026-02-01_001");

        service.write(directory);

        assertThatCode(() -> service.requireImportable(directory)).doesNotThrowAnyException();
    }

    @Test
    void partialExportIntoOtherVersionIsRefused() throws IOException {
        Files.writeString(directory.resolve("item.yaml"), "name: a");
        when(migrationService.databaseVersion()).thenReturn("2026-02-01_001");

        assertThatThrownBy(() -> service.requireExportable(directory, definition, true, false))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> service.requireExportable(directory, definition, true, true))
                .doesNotThrowAnyException();
    }
}
