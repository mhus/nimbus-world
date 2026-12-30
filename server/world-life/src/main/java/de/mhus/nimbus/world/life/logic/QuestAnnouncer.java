package de.mhus.nimbus.world.life.logic;

import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import de.mhus.nimbus.world.shared.world.QuestService;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Tells the players of an instance about their quests when the state of one has changed. */
@Service
@RequiredArgsConstructor
@Slf4j
public class QuestAnnouncer {

    private static final String NOTIFICATION_OVERLAY = "20";

    private final QuestService questService;
    private final SessionCommandService sessionCommandService;

    /**
     * @param worldId instance
     * @param states  qualified names of the changed states
     */
    public void announce(String worldId, Set<String> states) {
        if (states.isEmpty()) {
            return;
        }
        try {
            List<QuestService.Progress> changed = questService.progressOf(worldId, states);
            if (changed.isEmpty()) {
                return;
            }
            sessionCommandService.sendToWorld(worldId, QuestService.CMD_QUESTS, questService.shownQuests(worldId));
            changed.stream()
                    .filter(progress -> progress.isFinished()
                            && states.contains(progress.quest().state()))
                    .forEach(progress -> sessionCommandService.sendToWorld(
                            worldId,
                            "notification",
                            List.of(
                                    NOTIFICATION_OVERLAY,
                                    "null",
                                    finished(progress.quest().title()))));
        } catch (Exception e) {
            // The state is saved already, the rules have to go on
            log.error("Could not announce quests: worldId={}, states={}", worldId, states, e);
        }
    }

    private String finished(String title) {
        return I18nUtil.builder()
                .en("Quest completed: " + title)
                .de("Quest abgeschlossen: " + title)
                .build();
    }
}
