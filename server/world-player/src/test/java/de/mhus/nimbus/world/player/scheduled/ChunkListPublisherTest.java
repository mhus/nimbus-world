package de.mhus.nimbus.world.player.scheduled;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChunkListPublisherTest {

    @Test
    void eachInstanceGetsTheChunksOfItsOwnSessions() {
        WorldRedisMessagingService messaging = mock(WorldRedisMessagingService.class);
        SessionManager sessions = mock(SessionManager.class);
        Map<String, PlayerSession> all = Map.of(
                "a", session("r1:w1::i-a", true, "1:2"),
                "b", session("r1:w1::i-b", true, "3:4"),
                "c", session("r1:w1::i-c", false, "5:6"));
        when(sessions.getAllSessions()).thenReturn(all);

        new ChunkListPublisher(messaging, sessions, new JsonMapper()).publishChunkList();

        verify(messaging).publish(eq("r1:w1::i-a"), eq("c.full"), contains("[{\"cx\":1,\"cz\":2}]"));
        verify(messaging).publish(eq("r1:w1::i-b"), eq("c.full"), contains("[{\"cx\":3,\"cz\":4}]"));
        verifyNoMoreInteractions(messaging);
    }

    private PlayerSession session(String worldId, boolean authenticated, String chunk) {
        PlayerSession session = mock(PlayerSession.class);
        when(session.isAuthenticated()).thenReturn(authenticated);
        when(session.getWorldId()).thenReturn(WorldId.unchecked(worldId));
        when(session.getRegisteredChunks()).thenReturn(Set.of(chunk));
        return session;
    }
}
