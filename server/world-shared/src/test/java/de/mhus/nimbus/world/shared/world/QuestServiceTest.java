package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.world.QuestService.Quest;
import de.mhus.nimbus.world.shared.world.QuestService.Stage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QuestServiceTest {

    private static final String WORLD = "earth:town";
    private static final String INSTANCE = "earth:town::abc";

    private static final List<Stage> STAGES = List.of(
            new Stage("open", null, null), new Stage("search", "Find the key", null), new Stage("done", null, true));

    private final WAnythingService anythingService = mock(WAnythingService.class);
    private final LogicEditService logicEditService = mock(LogicEditService.class);
    private final LogicConditionService conditionService = mock(LogicConditionService.class);
    private final QuestService service = new QuestService(anythingService, logicEditService, conditionService);

    @Test
    void aQuestDefinesItsStateInTheBaseWorld() {
        Quest quest = service.save(INSTANCE, new Quest("key", "The key", null, null, STAGES));

        assertThat(quest.state()).isEqualTo("key.stage");
        verify(logicEditService).defineState(eq(WORLD), eq("key.stage"), eq("open"), any());
        verify(anythingService).put(WORLD, "quests", "key", "The key", null, "quest", quest);
    }

    @Test
    void aQuestThatCannotBePlayedIsRejected() {
        assertInvalid(List.of(new Stage("open", null, null)), "at least two");
        assertInvalid(List.of(new Stage("1", null, null), new Stage("done", null, true)), "has to be a word");
        assertInvalid(List.of(new Stage("open", null, null), new Stage("open", null, true)), "same value");
        assertInvalid(List.of(new Stage("open", null, null), new Stage("search", null, null)), "never end");
    }

    @Test
    void onlyStartedQuestsAreShown() {
        when(anythingService.findByWorldIdAndCollectionAndEnabled(WORLD, "quests", true))
                .thenReturn(List.of(entity("key"), entity("bread"), entity("wolf")));
        when(conditionService.loadState(INSTANCE))
                .thenReturn(Map.of(
                        "key", Map.of("stage", "search"),
                        "bread", Map.of("stage", "open"),
                        "wolf", Map.of("stage", "done")));

        assertThat(service.shownQuests(INSTANCE)).containsExactly("Title of key", "Find the key");
        assertThat(service.progressOf(INSTANCE, Set.of("wolf.stage", "door.open")))
                .singleElement()
                .satisfies(progress -> assertThat(progress.isFinished()).isTrue());
        assertThat(service.progressOf(INSTANCE, Set.of("door.open"))).isEmpty();
    }

    @Test
    void aTargetShowsTheValueOfAState() {
        Quest hunt = new Quest(
                "hunt",
                "The hunt",
                null,
                "hunt.stage",
                List.of(new Stage("open", null, null), new Stage("hunt", "Wolves: {hunt.count}/3", null)));
        when(anythingService.findByWorldIdAndCollectionAndEnabled(WORLD, "quests", true))
                .thenReturn(List.of(WAnything.builder().name("hunt").data(hunt).build()));
        when(conditionService.loadState(INSTANCE)).thenReturn(Map.of("hunt", Map.of("stage", "hunt", "count", 2)));

        assertThat(service.shownQuests(INSTANCE)).containsExactly("The hunt", "Wolves: 2/3");
        assertThat(service.progressOf(INSTANCE, Set.of("hunt.count"))).hasSize(1);
    }

    private static WAnything entity(String name) {
        return WAnything.builder()
                .name(name)
                .data(new Quest(name, "Title of " + name, null, name + ".stage", STAGES))
                .build();
    }

    private void assertInvalid(List<Stage> stages, String message) {
        assertThatThrownBy(() -> service.save(WORLD, new Quest("key", "The key", null, null, stages)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }
}
