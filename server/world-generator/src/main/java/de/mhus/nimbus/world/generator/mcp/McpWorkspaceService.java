package de.mhus.nimbus.world.generator.mcp;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorldCollectionService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.stereotype.Service;

/**
 * Keeps the {@link McpWorkspace} of each MCP session. The state lives in memory
 * like the MCP session itself: after a restart the client gets a new session and
 * has to select its workspace again, instead of silently working on a wrong world.
 */
@Service
@RequiredArgsConstructor
public class McpWorkspaceService {

    private static final Duration IDLE_TIMEOUT = Duration.ofHours(24);

    private final WWorldService worldService;
    private final WWorldCollectionService collectionService;
    private final WLayerService layerService;

    private final Map<String, Entry> workspaces = new ConcurrentHashMap<>();

    private record Entry(McpWorkspace workspace, Instant lastAccess) {}

    /** Workspace of the calling session, empty if none was selected. */
    public Optional<McpWorkspace> find(ToolContext context) {
        return sessionId(context)
                .map(id -> workspaces.computeIfPresent(id, (k, entry) -> new Entry(entry.workspace(), Instant.now())))
                .map(Entry::workspace);
    }

    /**
     * Change the workspace of the calling session. Selecting a world resets the
     * other defaults, without a world the current one is kept.
     *
     * @param layer   layer name or layer id
     * @param library collection for block types and textures, null to keep the current one or,
     *                with a new world, for the collection of its region
     */
    public McpWorkspace select(ToolContext context, String worldId, Integer epoch, String layer, String library) {
        String sessionId = sessionId(context)
                .orElseThrow(() -> new McpToolException("No MCP session, a workspace needs a client with sessions"));

        McpWorkspace current = StringUtils.isBlank(worldId)
                ? find(context).orElseThrow(() -> new McpToolException("worldId is required, no workspace selected"))
                : newWorkspace(requireWorld(worldId));

        Integer selectedEpoch = epoch == null ? current.epoch() : epoch;
        String layerId = current.layerId();
        String layerName = current.layerName();
        if (StringUtils.isNotBlank(layer)) {
            WLayer found = findLayer(current.worldId(), layer, selectedEpoch);
            layerId = found.getId();
            layerName = found.getName();
        }
        requireVisible(layerId, layerName, selectedEpoch);
        McpWorkspace selected = new McpWorkspace(
                current.worldId(),
                selectedEpoch,
                layerId,
                layerName,
                StringUtils.isBlank(library)
                        ? current.library()
                        : requireLibrary(library).getId());

        Instant now = Instant.now();
        workspaces.values().removeIf(entry -> entry.lastAccess().isBefore(now.minus(IDLE_TIMEOUT)));
        workspaces.put(sessionId, new Entry(selected, now));
        return selected;
    }

    /** Parse a world or collection id and make sure it exists. */
    public WorldId requireWorld(String worldId) {
        WorldId id = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));
        boolean exists = id.isCollection()
                ? collectionService.existsByWorldId(id.getId())
                : worldService.getByWorldId(id).isPresent();
        if (!exists) {
            throw new McpToolException("World not found: " + worldId);
        }
        return id;
    }

    /** Collection that owns block types and textures, for a world the one of its region. */
    public WorldId requireLibrary(String library) {
        WorldId id = requireWorld(library);
        return id.isCollection() ? id : requireWorld(id.toRegionCollection().getId());
    }

    private static McpWorkspace newWorkspace(WorldId world) {
        WorldId library = world.isCollection() ? world : world.toRegionCollection();
        return new McpWorkspace(world.getId(), null, null, null, library.getId());
    }

    private void requireVisible(String layerId, String layerName, Integer epoch) {
        if (layerId == null || epoch == null) {
            return;
        }
        List<Integer> epoches =
                layerService.findById(layerId).map(WLayer::getEpoches).orElse(List.of());
        if (epoches == null || !epoches.contains(epoch)) {
            throw new McpToolException(
                    "Layer " + layerName + " is not visible in epoch " + epoch + ", only in " + epoches);
        }
    }

    private WLayer findLayer(String worldId, String layer, Integer epoch) {
        return Optional.ofNullable(epoch)
                .flatMap(number -> layerService.findByWorldIdAndName(worldId, layer, number))
                .or(() -> layerService.findByWorldIdAndName(worldId, layer))
                .or(() -> layerService.findById(layer).filter(l -> worldId.equals(l.getWorldId())))
                .orElseThrow(() -> new McpToolException("Layer not found in " + worldId + ": " + layer));
    }

    private static Optional<String> sessionId(ToolContext context) {
        return Optional.ofNullable(context)
                .flatMap(McpToolUtils::getMcpExchange)
                .map(exchange -> exchange.sessionId());
    }
}
