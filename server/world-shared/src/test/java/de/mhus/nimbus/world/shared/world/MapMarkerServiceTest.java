package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.shared.dto.MapMarker;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MapMarkerServiceTest {

    private static final String WORLD = "earth:town::abc";
    private static final String PLAYER = "@user:hero";
    private static final String TYPE = "MAP_MARKER";

    private final WProgressService progressService = mock(WProgressService.class);
    private final PlayerQuestService questService = mock(PlayerQuestService.class);
    private final SessionCommandService sessionCommandService = mock(SessionCommandService.class);
    private final MapMarkerService service =
            new MapMarkerService(progressService, questService, sessionCommandService, new ObjectMapper());

    @Test
    void theFirstMarkerGetsItsOwnId() {
        when(progressService.findByWorldIdAndPlayerIdAndType(WORLD, PLAYER, TYPE))
                .thenReturn(List.of());
        when(progressService.save(eq(WORLD), eq(PLAYER), eq(TYPE), anyString(), any()))
                .thenAnswer(call -> progress(call.getArgument(3), 10, -20));

        MapMarker marker = service.setCustom(WORLD, PLAYER, 10, -20);

        assertThat(marker.id()).isNotBlank();
        verify(progressService).save(WORLD, PLAYER, TYPE, marker.id(), Map.of("x", 10, "z", -20));
    }

    @Test
    void settingTheMarkerAgainMovesItAndTellsTheClient() {
        when(progressService.findByWorldIdAndPlayerIdAndType(WORLD, PLAYER, TYPE))
                .thenReturn(List.of(progress("one", 1, 2)))
                .thenReturn(List.of(progress("one", 3, 4)));
        when(progressService.save(WORLD, PLAYER, TYPE, "one", Map.of("x", 3, "z", 4)))
                .thenReturn(progress("one", 3, 4));

        MapMarker marker = service.setCustom(WORLD, PLAYER, 3, 4);

        assertThat(marker.id()).isEqualTo("one");
        verify(sessionCommandService)
                .sendToPlayerInWorld(WORLD, PLAYER, "markers", service.commandArgs("custom", List.of(marker)));
    }

    @Test
    void aDeletedMarkerLeavesAnEmptyGroup() {
        when(progressService.findByWorldIdAndPlayerIdAndTypeAndQuest(WORLD, PLAYER, TYPE, "one"))
                .thenReturn(Optional.of(progress("one", 1, 2)));
        when(progressService.delete("db-one")).thenReturn(true);

        assertThat(service.deleteCustom(WORLD, PLAYER, "one")).isTrue();
        verify(sessionCommandService).sendToPlayerInWorld(WORLD, PLAYER, "markers", List.of("custom", "[]"));
    }

    @Test
    void anUnknownMarkerIsNotDeleted() {
        when(progressService.findByWorldIdAndPlayerIdAndTypeAndQuest(WORLD, PLAYER, TYPE, "other"))
                .thenReturn(Optional.empty());

        assertThat(service.deleteCustom(WORLD, PLAYER, "other")).isFalse();
        verifyNoInteractions(sessionCommandService);
    }

    @Test
    void theMapShowsTheOwnMarkerAndThoseOfTheQuest() {
        MapMarker place = new MapMarker("quest-1", "quest", 5, 6, "1", "orange", null);
        when(progressService.findByWorldIdAndPlayerIdAndType(WORLD, PLAYER, TYPE))
                .thenReturn(List.of(progress("one", 1, 2)));
        when(questService.view(WORLD, PLAYER)).thenReturn(new PlayerQuestService.QuestView(List.of(), List.of(place)));

        assertThat(service.list(WORLD, PLAYER)).extracting(MapMarker::id).containsExactly("one", "quest-1");
    }

    private static WProgress progress(String id, int x, int z) {
        return WProgress.builder()
                .id("db-" + id)
                .quest(id)
                .type(TYPE)
                .progressData(Map.of("x", x, "z", z))
                .build();
    }
}
