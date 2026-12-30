package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.session.SessionAuthenticatedConsumer;
import de.mhus.nimbus.world.shared.world.QuestService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Shows the quests of the instance when a player enters it. Changes are announced by world-life. */
@Service
@RequiredArgsConstructor
@Slf4j
public class QuestSessionService implements SessionAuthenticatedConsumer {

    private final QuestService questService;
    private final ClientService clientService;

    @Override
    public void onSessionAuthenticated(PlayerSession session) {
        if (session.getWorldId() == null) {
            return;
        }
        List<String> quests = questService.shownQuests(session.getWorldId().getId());
        if (!quests.isEmpty()) {
            clientService.sendCommand(session, QuestService.CMD_QUESTS, quests);
        }
    }
}
