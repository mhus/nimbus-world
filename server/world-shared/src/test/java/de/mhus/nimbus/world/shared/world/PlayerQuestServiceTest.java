package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.dto.MapMarker;
import de.mhus.nimbus.world.shared.dto.PlayerQuest;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.QuestService.Marker;
import de.mhus.nimbus.world.shared.world.QuestService.Progress;
import de.mhus.nimbus.world.shared.world.QuestService.Quest;
import de.mhus.nimbus.world.shared.world.QuestService.Stage;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlayerQuestServiceTest {

    private static final String INSTANCE = "earth:town::abc";
    private static final String CAVE = "earth:town:cave:abc";
    private static final String PLAYER = "@user:hero";

    private final QuestService questService = mock(QuestService.class);
    private final WProgressService progressService = mock(WProgressService.class);
    private final SessionCommandService sessionCommandService = mock(SessionCommandService.class);
    private final PlayerQuestService service =
            new PlayerQuestService(questService, progressService, sessionCommandService);

    @BeforeEach
    void twoQuests() {
        List<Progress> shown = List.of(
                progress("key", new Marker(1, 2, null, null, null), new Marker(3, 4, null, "B", "The mill")),
                progress("wolf", new Marker(5, 6, null, null, null), new Marker(7, 8, "cave", null, null)));
        when(questService.shown(anyString())).thenReturn(shown);
    }

    @Test
    void withoutAChoiceTheFirstQuestIsActive() {
        var view = service.view(INSTANCE, PLAYER);

        assertThat(view.quests())
                .extracting(PlayerQuest::name, PlayerQuest::active)
                .containsExactly(tuple("key", true), tuple("wolf", false));
        assertThat(view.markers())
                .extracting(MapMarker::x, MapMarker::label, MapMarker::title)
                .containsExactly(tuple(1, "1", "Title of key"), tuple(3, "B", "The mill"));
        assertThat(view.markers()).extracting(MapMarker::id).doesNotHaveDuplicates();
    }

    @Test
    void theChosenQuestIsTheFirstAndOnlyItsPlacesAreMarked() {
        chosen("wolf");

        var view = service.view(INSTANCE, PLAYER);

        assertThat(view.quests())
                .extracting(PlayerQuest::name, PlayerQuest::active)
                .containsExactly(tuple("wolf", true), tuple("key", false));
        assertThat(view.markers()).extracting(MapMarker::x).containsExactly(5);
    }

    @Test
    void aZoneHasItsOwnPlacesButTheSameActiveQuest() {
        chosen("wolf");

        assertThat(service.view(CAVE, PLAYER).markers())
                .extracting(MapMarker::x, MapMarker::label)
                .containsExactly(tuple(7, "2"));
    }

    @Test
    void afterTheChosenQuestTheNextOneIsActive() {
        chosen("finished");

        assertThat(service.view(INSTANCE, PLAYER).quests().getFirst().name()).isEqualTo("key");
    }

    @Test
    void activatingAQuestStoresItForTheInstanceAndTellsThePlayer() {
        assertThat(service.activate(CAVE, PLAYER, "wolf")).isTrue();

        verify(progressService).save(INSTANCE, PLAYER, "ACTIVE_QUEST", "active", Map.of("name", "wolf"));
        verify(sessionCommandService).sendToPlayerInWorld(CAVE, PLAYER, QuestService.CMD_REFRESH_QUESTS, List.of());
    }

    @Test
    void aQuestThatIsNotShownCannotBeActivated() {
        assertThat(service.activate(INSTANCE, PLAYER, "finished")).isFalse();

        verify(progressService, never()).save(any(), any(), any(), any(), any());
        verifyNoInteractions(sessionCommandService);
    }

    private void chosen(String name) {
        when(progressService.findByWorldIdAndPlayerIdAndTypeAndQuest(INSTANCE, PLAYER, "ACTIVE_QUEST", "active"))
                .thenReturn(Optional.of(
                        WProgress.builder().progressData(Map.of("name", name)).build()));
    }

    private static Progress progress(String name, Marker... markers) {
        Stage stage = new Stage("search", "Target of " + name, null, List.of(markers));
        return new Progress(new Quest(name, "Title of " + name, null, name + ".stage", List.of(stage)), stage);
    }
}
