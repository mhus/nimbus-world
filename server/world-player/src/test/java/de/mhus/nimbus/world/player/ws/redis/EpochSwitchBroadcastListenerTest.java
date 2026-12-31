package de.mhus.nimbus.world.player.ws.redis;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.service.ClientService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.ChunkSenderService;
import de.mhus.nimbus.world.player.ws.ChunkSenderService.ChunkCoord;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.EpochService;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class EpochSwitchBroadcastListenerTest {

    @Mock
    private WorldRedisMessagingService redisMessaging;

    @Mock
    private SessionManager sessionManager;

    @Mock
    private ChunkSenderService chunkSenderService;

    @Mock
    private ClientService clientService;

    @Mock
    private EpochService epochService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private EpochSwitchBroadcastListener listener;

    @Captor
    private ArgumentCaptor<BiConsumer<String, String>> handler;

    @Test
    void onlyTheInstanceOfTheStoryGoesOn() {
        PlayerSession inStory = session("earth:town::abc");
        PlayerSession elsewhere = session("earth:town::other");
        PlayerSession editor = session("earth:town::e-0");
        when(sessionManager.getAllSessions()).thenReturn(Map.of("1", inStory, "2", elsewhere, "3", editor));
        when(epochService.find("earth:town", 1))
                .thenReturn(Optional.of(
                        WEpochMeta.builder().epoch(1).title("Die Burg").build()));
        listener.subscribeToWorld("earth:town::abc");
        verify(redisMessaging).subscribe(eq("earth:town"), eq("epoch.switch"), handler.capture());

        handler.getValue().accept("topic", "{\"epoch\":1,\"instanceId\":\"earth:town::abc\"}");

        verify(inStory).setEpoch(1);
        verify(chunkSenderService).sendChunksAsync(inStory, List.of(new ChunkCoord(2, -3)));
        verify(clientService).sendCommand(inStory, "notification", List.of("20", "null", "Die Burg"));
        verify(elsewhere, never()).setEpoch(anyInt());
        verify(editor, never()).setEpoch(anyInt());
        verify(chunkSenderService, never()).sendChunksAsync(eq(elsewhere), any());
    }

    private static PlayerSession session(String worldId) {
        PlayerSession session = mock(PlayerSession.class);
        when(session.isAuthenticated()).thenReturn(true);
        when(session.getWorldId()).thenReturn(WorldId.unchecked(worldId));
        lenient().when(session.getRegisteredChunks()).thenReturn(Set.of("2:-3"));
        return session;
    }
}
