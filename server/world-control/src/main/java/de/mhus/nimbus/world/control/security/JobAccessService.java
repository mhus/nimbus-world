package de.mhus.nimbus.world.control.security;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.sync.ResourceSyncService;
import de.mhus.nimbus.world.shared.access.AccessValidator;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.job.NextJob;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks if a user may start a job. A job belongs to one world, but its executor can work on others:
 * the ones named in its parameters, the one of an external resource, or all of them.
 */
@Service
@RequiredArgsConstructor
public class JobAccessService {

    /** Executors that work on all worlds. */
    private static final Set<String> SECTOR_EXECUTORS =
            Set.of("repair-all-worlds-resource", "delete-orphaned-world-resources");

    private static final String EXTERNAL_RESOURCE_SYNC = "externalResourceSync";
    private static final String WORLD_PARAMETER_SUFFIX = "worldid";

    private final AccessValidator accessValidator;
    private final WAnythingService anythingService;
    private final ObjectMapper objectMapper;

    /**
     * @param worldId world the job belongs to, the access to it has to be checked already
     */
    public boolean mayRun(HttpServletRequest request, String worldId, String executor, Map<String, String> parameters) {
        if (accessValidator.isSectorAdmin(request)) return true;
        if (executor == null || SECTOR_EXECUTORS.contains(executor)) return false;
        if (parameters == null) return true;

        boolean worldsAllowed = parameters.entrySet().stream()
                .filter(entry -> entry.getKey().toLowerCase(Locale.ROOT).endsWith(WORLD_PARAMETER_SUFFIX))
                .map(Map.Entry::getValue)
                .filter(StringUtils::isNotBlank)
                .allMatch(target -> accessValidator.hasEditorAccess(request, target));
        return worldsAllowed
                && (!EXTERNAL_RESOURCE_SYNC.equals(executor) || maySync(request, worldId, parameters.get("name")));
    }

    /** A follow-up job runs in the same world. */
    public boolean mayRun(HttpServletRequest request, String worldId, NextJob job) {
        return job == null || mayRun(request, worldId, job.getExecutor(), job.getParameters());
    }

    private boolean maySync(HttpServletRequest request, String worldId, String name) {
        if (StringUtils.isBlank(name)) return true;
        String baseWorldId = WorldId.unchecked(worldId).toBaseWorldId().getId();
        return anythingService
                .findByWorldIdAndCollectionAndName(baseWorldId, ResourceSyncService.COLLECTION_NAME, name)
                .map(entity -> objectMapper.convertValue(entity.getData(), ExternalResourceDTO.class))
                .map(ExternalResourceDTO::getWorldId)
                .filter(StringUtils::isNotBlank)
                .map(target -> accessValidator.hasEditorAccess(request, target))
                .orElse(true);
    }
}
