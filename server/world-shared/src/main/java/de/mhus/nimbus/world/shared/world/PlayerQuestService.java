package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.MapMarker;
import de.mhus.nimbus.world.shared.dto.PlayerQuest;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.QuestService.Marker;
import de.mhus.nimbus.world.shared.world.QuestService.Progress;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Quests as one player sees them. All players of an instance have the same quests, but each of them follows one of
 * them, the active quest. It is the same in the main world and the zones of an instance.
 */
@Service
@RequiredArgsConstructor
public class PlayerQuestService {

    /** Group of the markers that belong to the active quest. */
    public static final String GROUP_QUEST = "quest";

    private static final String PROGRESS_TYPE = "ACTIVE_QUEST";
    private static final String PROGRESS_KEY = "active";
    private static final String FIELD_NAME = "name";
    private static final String MARKER_COLOR = "#f59e0b";

    private final QuestService questService;
    private final WProgressService progressService;
    private final SessionCommandService sessionCommandService;

    /**
     * @param quests  the active one is the first
     * @param markers places of the active quest in this world or zone
     */
    public record QuestView(List<PlayerQuest> quests, List<MapMarker> markers) {}

    /** Without a choice, or if the chosen quest is done, the first quest is active. */
    public QuestView view(String worldId, String playerId) {
        List<Progress> shown = questService.shown(worldId);
        if (shown.isEmpty()) {
            return new QuestView(List.of(), List.of());
        }
        String chosen = chosenQuest(worldId, playerId).orElse(null);
        Progress active = shown.stream()
                .filter(progress -> progress.quest().name().equals(chosen))
                .findFirst()
                .orElse(shown.getFirst());
        List<PlayerQuest> quests = Stream.concat(
                        Stream.of(active), shown.stream().filter(progress -> !progress.equals(active)))
                .map(progress -> toPlayerQuest(progress, progress.equals(active)))
                .toList();
        return new QuestView(quests, markersOf(active, WorldId.unchecked(worldId)));
    }

    /** @return false if the player has no such quest at the moment */
    public boolean activate(String worldId, String playerId, String questName) {
        if (questService.shown(worldId).stream()
                .noneMatch(progress -> progress.quest().name().equals(questName))) {
            return false;
        }
        progressService.save(instanceOf(worldId), playerId, PROGRESS_TYPE, PROGRESS_KEY, Map.of(FIELD_NAME, questName));
        sessionCommandService.sendToPlayerInWorld(worldId, playerId, QuestService.CMD_REFRESH_QUESTS, List.of());
        return true;
    }

    private Optional<String> chosenQuest(String worldId, String playerId) {
        return progressService
                .findByWorldIdAndPlayerIdAndTypeAndQuest(instanceOf(worldId), playerId, PROGRESS_TYPE, PROGRESS_KEY)
                .map(progress -> progress.getProgressData().get(FIELD_NAME))
                .map(Object::toString);
    }

    private static String instanceOf(String worldId) {
        return LogicConditionService.logicWorldId(WorldId.unchecked(worldId));
    }

    private static PlayerQuest toPlayerQuest(Progress progress, boolean active) {
        return new PlayerQuest(
                progress.quest().name(),
                progress.quest().title(),
                progress.stage().target(),
                active);
    }

    /** Coordinates of another zone would point to a wrong place. */
    private static List<MapMarker> markersOf(Progress progress, WorldId world) {
        List<Marker> markers = Objects.requireNonNullElse(progress.stage().markers(), List.of());
        return IntStream.range(0, markers.size())
                .filter(index -> StringUtils.defaultString(markers.get(index).zone())
                        .equals(StringUtils.defaultString(world.getZone())))
                .mapToObj(index -> toMapMarker(progress, markers.get(index), index + 1))
                .toList();
    }

    private static MapMarker toMapMarker(Progress progress, Marker marker, int number) {
        return new MapMarker(
                String.join(
                        "-",
                        GROUP_QUEST,
                        progress.quest().name(),
                        progress.stage().value(),
                        String.valueOf(number)),
                GROUP_QUEST,
                marker.x(),
                marker.z(),
                StringUtils.defaultIfBlank(marker.label(), String.valueOf(number)),
                MARKER_COLOR,
                StringUtils.defaultIfBlank(marker.title(), progress.quest().title()));
    }
}
