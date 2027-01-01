package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.util.I18nUtil;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Moves a player to the place chosen on the map. Who is dead has to stay. */
@Service
@RequiredArgsConstructor
public class FastTravelSessionService {

    /** Client command that teleports with the splash screen of the world, arguments are x, y and z. */
    private static final String CLIENT_COMMAND = "travel";

    private final ClientService clientService;

    public void travel(PlayerSession session, List<String> position) {
        if (session.getGameplayData() instanceof AdventureData data && data.getDeathTimestamp() > 0) {
            clientService.sendSystemNotification(
                    session,
                    I18nUtil.builder().en("Fast travel").de("Schnellreise").build(),
                    I18nUtil.builder()
                            .en("The dead cannot travel")
                            .de("Tote können nicht reisen")
                            .build());
            return;
        }
        clientService.sendCommand(session, CLIENT_COMMAND, position);
    }
}
