package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.world.shared.dto.MapMarker;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Markers a player sees on the map and in the compass. Each instance of a world has its own. */
@Service
@RequiredArgsConstructor
public class MapMarkerService {

    /** Client command that replaces all markers of a group, arguments are the group and the markers as JSON. */
    public static final String CMD_MARKERS = "markers";
    /** Markers the player has set. */
    public static final String GROUP_CUSTOM = "custom";

    private static final String PROGRESS_TYPE = "MAP_MARKER";
    private static final String CUSTOM_LABEL = "X";
    private static final String CUSTOM_COLOR = "#3b82f6";
    private static final String FIELD_X = "x";
    private static final String FIELD_Z = "z";

    private final WProgressService progressService;
    private final PlayerQuestService questService;
    private final SessionCommandService sessionCommandService;
    private final ObjectMapper objectMapper;

    /** All markers the player sees in this instance, the own ones and those of the active quest. */
    public List<MapMarker> list(String worldId, String playerId) {
        return Stream.concat(
                        listCustom(worldId, playerId).stream(), questService.view(worldId, playerId).markers().stream())
                .toList();
    }

    public List<MapMarker> listCustom(String worldId, String playerId) {
        return progressService.findByWorldIdAndPlayerIdAndType(worldId, playerId, PROGRESS_TYPE).stream()
                .map(MapMarkerService::toCustomMarker)
                .toList();
    }

    /** Set the marker of the player. There is only one, it moves if it is set already. */
    public MapMarker setCustom(String worldId, String playerId, int x, int z) {
        String id = listCustom(worldId, playerId).stream()
                .findFirst()
                .map(MapMarker::id)
                .orElseGet(() -> UUID.randomUUID().toString());
        WProgress saved = progressService.save(worldId, playerId, PROGRESS_TYPE, id, Map.of(FIELD_X, x, FIELD_Z, z));
        announceCustom(worldId, playerId);
        return toCustomMarker(saved);
    }

    /** @return false if the player has no such marker */
    public boolean deleteCustom(String worldId, String playerId, String markerId) {
        boolean deleted = progressService
                .findByWorldIdAndPlayerIdAndTypeAndQuest(worldId, playerId, PROGRESS_TYPE, markerId)
                .map(progress -> progressService.delete(progress.getId()))
                .orElse(false);
        if (deleted) {
            announceCustom(worldId, playerId);
        }
        return deleted;
    }

    /** Arguments of {@link #CMD_MARKERS}. */
    public List<String> commandArgs(String group, List<MapMarker> markers) {
        return List.of(group, objectMapper.writeValueAsString(markers));
    }

    private void announceCustom(String worldId, String playerId) {
        sessionCommandService.sendToPlayerInWorld(
                worldId, playerId, CMD_MARKERS, commandArgs(GROUP_CUSTOM, listCustom(worldId, playerId)));
    }

    private static MapMarker toCustomMarker(WProgress progress) {
        return new MapMarker(
                progress.getQuest(),
                GROUP_CUSTOM,
                coordinate(progress, FIELD_X),
                coordinate(progress, FIELD_Z),
                CUSTOM_LABEL,
                CUSTOM_COLOR,
                progress.getTitle());
    }

    private static int coordinate(WProgress progress, String field) {
        return ((Number) progress.getProgressData().get(field)).intValue();
    }
}
