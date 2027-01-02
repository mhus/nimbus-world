package de.mhus.nimbus.world.player.ws.handlers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.ChunkSenderService;
import de.mhus.nimbus.world.player.ws.NetworkMessage;
import de.mhus.nimbus.world.player.ws.PathwayBroadcastService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ChunkRegistrationHandlerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final ChunkSenderService sender = mock(ChunkSenderService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final ChunkRegistrationHandler handler = new ChunkRegistrationHandler(
            sender, mock(PathwayBroadcastService.class), objectMapper, mock(WorldRedisMessagingService.class));

    @BeforeEach
    void setUp() {
        when(session.getWebSocketSession()).thenReturn(mock(WebSocketSession.class));
        when(session.getWorldId()).thenReturn(WorldId.of("ymir:Mist").orElseThrow());
        when(session.isAuthenticated()).thenReturn(true);
    }

    @Test
    void sendsTheChunksAroundThePlayer() throws Exception {
        register(3, 2);

        assertThat(sentChunks()).hasSize(25);
        verify(session).registerChunk(1, 1);
        verify(session).registerChunk(5, 5);
    }

    @Test
    void sendsNothingBeforeTheLogin() throws Exception {
        when(session.isAuthenticated()).thenReturn(false);

        register(3, 2);

        verifyNoInteractions(sender);
        verify(session, never()).registerChunk(anyInt(), anyInt());
    }

    @Test
    void limitsTheRange() throws Exception {
        register(Integer.MAX_VALUE, Integer.MAX_VALUE);

        verify(session, times(ChunkRequestLimit.MAX_CHUNKS)).registerChunk(anyInt(), anyInt());
    }

    private void register(int center, int range) throws Exception {
        handler.handle(
                session,
                NetworkMessage.builder()
                        .t("c.r")
                        .d(objectMapper.readTree("{\"cx\":%d,\"cz\":%d,\"lr\":%d}".formatted(center, center, range)))
                        .build());
    }

    @SuppressWarnings("unchecked")
    private List<Object> sentChunks() {
        ArgumentCaptor<List<?>> chunks = ArgumentCaptor.forClass(List.class);
        verify(sender).sendChunksAsync(eq(session), (List) chunks.capture());
        return (List<Object>) chunks.getValue();
    }
}
