package de.mhus.nimbus.world.player.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.session.PlayerSession;
import java.util.List;
import org.junit.jupiter.api.Test;

class FastTravelSessionServiceTest {

    private static final List<String> POSITION = List.of("1", "60", "-2");

    private final ClientService clientService = mock(ClientService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final AdventureData data = new AdventureData();
    private final FastTravelSessionService service = new FastTravelSessionService(clientService);

    @Test
    void theClientMovesThePlayer() {
        when(session.getGameplayData()).thenReturn(data);

        service.travel(session, POSITION);

        verify(clientService).sendCommand(session, "travel", POSITION);
    }

    @Test
    void theDeadStay() {
        when(session.getGameplayData()).thenReturn(data);
        data.setDeathTimestamp(1);

        service.travel(session, POSITION);

        verify(clientService, never()).sendCommand(any(), anyString(), anyList());
        verify(clientService).sendSystemNotification(eq(session), anyString(), anyString());
    }

    @Test
    void fightersStayUntilTheFightIsOver() {
        when(session.getGameplayData()).thenReturn(data);

        data.setCombatIdleTimer(AdventureData.COMBAT_SECONDS - 1);
        service.travel(session, POSITION);
        verify(clientService, never()).sendCommand(any(), anyString(), anyList());
        verify(clientService).sendSystemNotification(eq(session), anyString(), anyString());

        data.setCombatIdleTimer(AdventureData.COMBAT_SECONDS);
        service.travel(session, POSITION);
        verify(clientService).sendCommand(session, "travel", POSITION);
    }
}
