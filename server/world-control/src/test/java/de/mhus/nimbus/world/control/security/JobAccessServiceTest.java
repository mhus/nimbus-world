package de.mhus.nimbus.world.control.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.access.AccessValidator;
import de.mhus.nimbus.world.shared.job.NextJob;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class JobAccessServiceTest {

    private static final String MINE = "ymir:Mine";
    private static final String OTHER = "ymir:Other";

    private final AccessValidator accessValidator = mock(AccessValidator.class);
    private final WAnythingService anythingService = mock(WAnythingService.class);
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final JobAccessService service = new JobAccessService(
            accessValidator, anythingService, JsonMapper.builder().build());

    @BeforeEach
    void setUp() {
        when(accessValidator.hasEditorAccess(request, MINE)).thenReturn(true);
    }

    @Test
    void jobsInTheOwnWorldAreAllowed() {
        assertThat(mayRun("regenerate-chunks", Map.of())).isTrue();
        assertThat(mayRun("create-world-defaults", Map.of("worldId", MINE))).isTrue();
    }

    @Test
    void parametersCannotNameAForeignWorld() {
        assertThat(mayRun("delete-world-resources", Map.of("worldId", OTHER))).isFalse();
        assertThat(mayRun("duplicate-world", Map.of("sourceWorldId", MINE, "targetWorldId", OTHER)))
                .isFalse();
    }

    @Test
    void jobsForAllWorldsNeedASectorAdmin() {
        assertThat(mayRun("delete-orphaned-world-resources", Map.of())).isFalse();

        when(accessValidator.isSectorAdmin(request)).thenReturn(true);
        assertThat(mayRun("delete-orphaned-world-resources", Map.of())).isTrue();
    }

    @Test
    void syncChecksTheWorldOfTheDefinition() {
        define("own", MINE);
        define("foreign", "@shared:n");

        assertThat(mayRun("externalResourceSync", Map.of("name", "own"))).isTrue();
        assertThat(mayRun("externalResourceSync", Map.of("name", "foreign"))).isFalse();
    }

    @Test
    void followUpJobsAreCheckedToo() {
        NextJob next = NextJob.builder()
                .executor("delete-world-resources")
                .parameters(Map.of("worldId", OTHER))
                .build();

        assertThat(service.mayRun(request, MINE, next)).isFalse();
        assertThat(service.mayRun(request, MINE, null)).isTrue();
    }

    private boolean mayRun(String executor, Map<String, String> parameters) {
        return service.mayRun(request, MINE, executor, parameters);
    }

    private void define(String name, String worldId) {
        WAnything entity = new WAnything();
        entity.setData(Map.of("worldId", worldId, "autoGit", false));
        when(anythingService.findByWorldIdAndCollectionAndName(MINE, "externalResource", name))
                .thenReturn(Optional.of(entity));
    }
}
