package de.mhus.nimbus.world.control.service.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.dataformat.yaml.YAMLMapper;

class ResourceSyncServiceTest {

    private static final String LOCAL_PATH = "repos/shared";

    private final WorldId worldId = WorldId.of("@shared:n").orElseThrow();
    private final RepositoryControl repositoryControl = mock(RepositoryControl.class);
    private final ResourceSyncType syncType = mock(ResourceSyncType.class);

    @TempDir
    Path baseDir;

    private GitHelper gitHelper;
    private ResourceSyncService service;
    private ExternalResourceDTO definition;

    @BeforeEach
    void setUp() throws Exception {
        ExternalResourcePathValidator pathValidator = new ExternalResourcePathValidator(baseDir.toString());
        gitHelper = new GitHelper(repositoryControl, mock(SSettingsService.class), pathValidator);
        service = new ResourceSyncService(
                List.of(syncType), gitHelper, pathValidator, mock(SyncManifestService.class), new YAMLMapper());
        definition = ExternalResourceDTO.builder()
                .worldId("@shared:n")
                .localPath(LOCAL_PATH)
                .types(List.of("asset"))
                .autoGit(true)
                .build();

        when(syncType.name()).thenReturn("asset");
        when(syncType.export(any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(new ResourceSyncType.ExportResult(3, 1, List.of()));
        when(syncType.importData(any(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(new ResourceSyncType.ImportResult(3, 1, List.of()));
        when(repositoryControl.isGitRepository(any())).thenReturn(true);
    }

    @Test
    void exportWorksInTheBaseDirAndKeepsTheConfiguredPath() throws Exception {
        var result = service.export(worldId, definition, false, false);

        assertThat(result.success()).isTrue();
        assertThat(definition.getLocalPath()).isEqualTo(LOCAL_PATH);
        verify(syncType).export(baseDir.resolve(LOCAL_PATH), worldId, false, false);
        verify(repositoryControl).commitAndPush(eq(baseDir.resolve(LOCAL_PATH)), anyString(), any(), any());
    }

    @Test
    void importKeepsTheConfiguredPath() {
        var result = service.importData(worldId, definition, false, false);

        assertThat(result.success()).isTrue();
        assertThat(definition.getLocalPath()).isEqualTo(LOCAL_PATH);
    }

    @Test
    void failedPushFailsTheExport() throws Exception {
        doThrow(new IOException("not authorized"))
                .when(repositoryControl)
                .commitAndPush(any(), anyString(), any(), any());

        var result = service.export(worldId, definition, false, false);

        assertThat(result.success()).isFalse();
        assertThat(result.entityCount()).isEqualTo(3);
        assertThat(result.errorMessage()).contains("not authorized").contains("3 entities exported");
    }

    @Test
    void missingRepositoryFailsTheExport() {
        when(repositoryControl.isGitRepository(any())).thenReturn(false);

        var result = service.export(worldId, definition, false, false);

        assertThat(result.success()).isFalse();
        assertThat(result.errorMessage()).contains("Not a git repository");
    }

    @Test
    void failedPullStopsTheImportButNotTheExport() throws Exception {
        doThrow(new IOException("conflict")).when(repositoryControl).pull(any(), any(), any());

        assertThat(service.export(worldId, definition, false, false).success()).isTrue();
        var result = service.importData(worldId, definition, false, false);

        assertThat(result.success()).isFalse();
        assertThat(result.errorMessage()).contains("conflict");
        verify(syncType, never()).importData(any(), any(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void failedFilesAreReported() throws Exception {
        when(syncType.export(any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(new ResourceSyncType.ExportResult(3, 0, List.of("asset a: broken")));
        when(syncType.importData(any(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(new ResourceSyncType.ImportResult(3, 0, List.of("assets/a: broken")));

        var exported = service.export(worldId, definition, false, false);
        var imported = service.importData(worldId, definition, false, false);

        assertThat(exported.success()).isFalse();
        assertThat(exported.errorMessage()).contains("3 entities exported").contains("asset a: broken");
        assertThat(imported.success()).isFalse();
        assertThat(imported.errorMessage()).contains("3 entities imported").contains("assets/a: broken");
    }

    @Test
    void unknownTypesAreAnError() {
        definition.setTypes(List.of("asset", "assets"));

        assertThat(service.importData(worldId, definition, false, false).errorMessage())
                .contains("Unknown type: assets");
    }

    @Test
    void validateChecksThePathInTheBaseDir() {
        when(repositoryControl.validate(eq(baseDir.resolve(LOCAL_PATH)), any(), any(), any()))
                .thenReturn("path ok");

        assertThat(gitHelper.validate(definition)).startsWith("path ok");
    }
}
