package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Moves a player to the place chosen on the map. Who is dead or in a fight has to stay. */
@Service
@RequiredArgsConstructor
public class FastTravelSessionService {

    /** Client command that teleports with the splash screen of the world, arguments are x, y and z. */
    private static final String CLIENT_COMMAND = "travel";

    private final ClientService clientService;

    public void travel(PlayerSession session, List<String> position) {
        if (session.getGameplayData() instanceof AdventureData data) {
            if (data.getDeathTimestamp() > 0) {
                refuse(session, "The dead cannot travel", "Tote können nicht reisen");
                return;
            }
            if (data.isInCombat()) {
                refuse(session, "You cannot travel during a fight", "Im Kampf kannst du nicht reisen");
                return;
            }
        }
        clientService.sendCommand(session, CLIENT_COMMAND, position);
    }

    private void refuse(PlayerSession session, String en, String de) {
        clientService.sendSystemNotification(
                session,
                I18nUtil.builder().en("Fast travel").de("Schnellreise").build(),
                I18nUtil.builder().en(en).de(de).build());
    }
}
