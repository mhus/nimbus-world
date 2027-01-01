package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.session.SessionAuthenticatedConsumer;
import de.mhus.nimbus.world.shared.world.MapMarkerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Shows the markers of a player in the compass when the player enters a world. */
@Service
@RequiredArgsConstructor
public class MapMarkerSessionService implements SessionAuthenticatedConsumer {

    private final MapMarkerService markerService;
    private final ClientService clientService;

    @Override
    public void onSessionAuthenticated(PlayerSession session) {
        if (session.getWorldId() == null || session.getEntityId() == null) {
            return;
        }
        // Also without markers, a client that connects again may still show old ones
        clientService.sendCommand(
                session,
                MapMarkerService.CMD_MARKERS,
                markerService.commandArgs(
                        MapMarkerService.GROUP_CUSTOM,
                        markerService.listCustom(session.getWorldId().getId(), session.getEntityId())));
    }
}
