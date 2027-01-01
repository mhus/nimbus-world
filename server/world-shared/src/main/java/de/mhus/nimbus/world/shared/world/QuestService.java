package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Quests of a world. A quest is a state of the Logic Machine that runs through stages, dialogs, blocks and items
 * change it. The quest itself only tells what the player has to do in each stage. The definition belongs to the base
 * world, each instance has its own stage.
 */
@Service
@RequiredArgsConstructor
public class QuestService {

    /** Client command that replaces the shown quests, arguments are title and target of each of them. */
    public static final String CMD_QUESTS = "quests";
    /** Session command for world-player, which then shows each player the own view of the quests. */
    public static final String CMD_REFRESH_QUESTS = "refresh-quests";

    private static final String COLLECTION = "quests";
    private static final String DEFAULT_STATE = "stage";
    private static final int MAX_LABEL_LENGTH = 2;
    /** Value of a state in a target, e.g. {hunt.count} */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z_]\\w*\\.[a-zA-Z_]\\w*)}");

    private final WAnythingService anythingService;
    private final LogicEditService logicEditService;
    private final LogicConditionService conditionService;

    /**
     * @param name   technical name, also the package of its state if that has none
     * @param state  state of the Logic Machine as package.name, default name.stage
     * @param stages in the order they are played, the first one is the stage before the quest has started
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Quest(String name, String title, String description, String state, List<Stage> stages) {}

    /**
     * @param value    value of the state
     * @param target   what the player has to do, {package.name} is the value of a state, null if the quest is not
     *                 shown in this stage
     * @param finished true if the quest is done with this stage
     * @param markers  places the player has to go to, null if there are none
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Stage(String value, String target, Boolean finished, List<Marker> markers) {}

    /**
     * @param zone  zone the coordinates belong to, null for the main world
     * @param label one or two characters, default is the number of the marker
     * @param title name of the place, default is the title of the quest
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Marker(Integer x, Integer z, String zone, String label, String title) {}

    /** @param stage current stage in an instance, null if the state has a value without a stage */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Progress(Quest quest, Stage stage) {

        public boolean isShown() {
            return stage != null && !isFinished() && StringUtils.isNotBlank(stage.target());
        }

        public boolean isFinished() {
            return stage != null && Boolean.TRUE.equals(stage.finished());
        }
    }

    /** Create or replace a quest and define its state. */
    public Quest save(String worldId, Quest quest) {
        String mainWorldId = mainWorldId(worldId);
        Quest valid = validate(quest);
        logicEditService.defineState(
                mainWorldId, valid.state(), valid.stages().getFirst().value(), "Stage of quest " + valid.title());

        anythingService.put(mainWorldId, COLLECTION, valid.name(), valid.title(), valid.description(), "quest", valid);
        return valid;
    }

    /** Delete the definition of a quest. Its state, rules and dialogs stay. */
    public void delete(String worldId, String name) {
        if (!anythingService.exists(mainWorldId(worldId), COLLECTION, name)) {
            throw new IllegalArgumentException("Quest not found: " + name);
        }
        anythingService.deleteByWorldIdAndCollectionAndName(mainWorldId(worldId), COLLECTION, name);
    }

    public List<Quest> list(String worldId) {
        return anythingService.findByWorldIdAndCollectionAndEnabled(mainWorldId(worldId), COLLECTION, true).stream()
                .map(entity -> entity.getDataAs(Quest.class).orElse(null))
                .filter(Objects::nonNull)
                .toList();
    }

    /** All quests with their current stage in this instance. */
    public List<Progress> progress(String worldId) {
        List<Quest> quests = list(worldId);
        if (quests.isEmpty()) {
            return List.of();
        }
        Map<String, Object> state = conditionService.loadState(worldId);
        return quests.stream()
                .map(quest -> new Progress(quest, stageOf(quest, state)))
                .toList();
    }

    /** Quests whose stage or target depends on one of these states. */
    public List<Progress> progressOf(String worldId, Set<String> states) {
        if (list(worldId).stream().noneMatch(quest -> dependsOn(quest, states))) {
            return List.of();
        }
        return progress(worldId).stream()
                .filter(progress -> dependsOn(progress.quest(), states))
                .toList();
    }

    private static boolean dependsOn(Quest quest, Set<String> states) {
        return states.contains(quest.state())
                || quest.stages().stream()
                        .map(Stage::target)
                        .filter(Objects::nonNull)
                        .flatMap(target -> PLACEHOLDER.matcher(target).results())
                        .anyMatch(placeholder -> states.contains(placeholder.group(1)));
    }

    /** Quests the players of this instance can work on. */
    public List<Progress> shown(String worldId) {
        return progress(worldId).stream().filter(Progress::isShown).toList();
    }

    private static Stage stageOf(Quest quest, Map<String, Object> state) {
        String value = valueOf(state, quest.state());
        return quest.stages().stream()
                .filter(stage -> stage.value().equals(value))
                .findFirst()
                .map(stage ->
                        new Stage(stage.value(), withValues(stage.target(), state), stage.finished(), stage.markers()))
                .orElse(null);
    }

    private static String withValues(String target, Map<String, Object> state) {
        return target == null
                ? null
                : PLACEHOLDER
                        .matcher(target)
                        .replaceAll(placeholder -> Matcher.quoteReplacement(
                                StringUtils.defaultString(valueOf(state, placeholder.group(1)))));
    }

    private static String valueOf(Map<String, Object> state, String name) {
        String[] key = name.split("\\.", 2);
        Object value = state.get(key[0]) instanceof Map<?, ?> values ? values.get(key[1]) : null;
        return value == null ? null : value.toString();
    }

    private Quest validate(Quest quest) {
        if (StringUtils.isAnyBlank(quest.name(), quest.title())) {
            throw new IllegalArgumentException("A quest needs a name and a title");
        }
        List<Stage> stages = quest.stages() == null ? List.of() : quest.stages();
        if (stages.size() < 2) {
            throw new IllegalArgumentException("A quest needs at least two stages, the first one is before its start");
        }
        for (Stage stage : stages) {
            // Numbers and booleans are no text in the state, dialogs and rules would compare them in vain
            if (StringUtils.isBlank(stage.value())
                    || !(LogicStateExpression.parseValue(stage.value()) instanceof String)) {
                throw new IllegalArgumentException("Value of a stage has to be a word, not " + stage.value());
            }
            if (stage.markers() != null) {
                stage.markers().forEach(QuestService::validate);
            }
        }
        if (stages.stream().map(Stage::value).distinct().count() < stages.size()) {
            throw new IllegalArgumentException("Two stages have the same value");
        }
        if (stages.stream().noneMatch(stage -> Boolean.TRUE.equals(stage.finished()))) {
            throw new IllegalArgumentException("No stage is finished, the quest would never end");
        }
        String state = StringUtils.defaultIfBlank(quest.state(), DEFAULT_STATE);
        return new Quest(
                quest.name(),
                quest.title(),
                quest.description(),
                LogicStateExpression.qualifyKey(state, quest.name()),
                stages);
    }

    private static void validate(Marker marker) {
        if (marker.x() == null || marker.z() == null) {
            throw new IllegalArgumentException("A marker needs x and z");
        }
        if (StringUtils.length(marker.label()) > MAX_LABEL_LENGTH) {
            throw new IllegalArgumentException(
                    "Label of a marker has at most " + MAX_LABEL_LENGTH + " characters, not " + marker.label());
        }
    }

    private static String mainWorldId(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toMainWorld()
                .getId();
    }
}
