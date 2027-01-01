package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.session.SessionAuthenticatedConsumer;
import de.mhus.nimbus.world.shared.world.MapMarkerService;
import de.mhus.nimbus.world.shared.world.PlayerQuestService;
import de.mhus.nimbus.world.shared.world.PlayerQuestService.QuestView;
import de.mhus.nimbus.world.shared.world.QuestService;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Shows a player the quests of the instance and the places of the active one, when the player enters it and when
 * world-life or world-control tell that something has changed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class QuestSessionService implements SessionAuthenticatedConsumer {

    private final PlayerQuestService questService;
    private final MapMarkerService markerService;
    private final ClientService clientService;

    @Override
    public void onSessionAuthenticated(PlayerSession session) {
        show(session);
    }

    public void show(PlayerSession session) {
        if (session.getWorldId() == null || session.getEntityId() == null) {
            return;
        }
        try {
            QuestView view = questService.view(session.getWorldId().getId(), session.getEntityId());
            List<String> quests = view.quests().stream()
                    .flatMap(quest -> Stream.of(quest.title(), quest.target()))
                    .toList();
            clientService.sendCommand(session, QuestService.CMD_QUESTS, quests);
            clientService.sendCommand(
                    session,
                    MapMarkerService.CMD_MARKERS,
                    markerService.commandArgs(PlayerQuestService.GROUP_QUEST, view.markers()));
        } catch (Exception e) {
            // Other sessions still have to get theirs
            log.error("Could not show quests: sessionId={}", session.getSessionId(), e);
        }
    }
}
