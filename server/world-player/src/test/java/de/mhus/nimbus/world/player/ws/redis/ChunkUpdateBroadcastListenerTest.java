package de.mhus.nimbus.world.player.ws.redis;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.network.messages.ChunkDataTransferObject;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.ChunkSenderService;
import de.mhus.nimbus.world.player.ws.ChunkSenderService.ChunkCoord;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.WChunk;
import de.mhus.nimbus.world.shared.world.WChunkService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.BinaryMessage;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class ChunkUpdateBroadcastListenerTest {

    private static final String WORLD = "earth:town";
    private static final List<ChunkCoord> CHUNK = List.of(new ChunkCoord(2, 3));

    @Mock
    private WorldRedisMessagingService messaging;

    @Mock
    private SessionManager sessionManager;

    @Mock
    private WChunkService chunkService;

    @Mock
    private ChunkSenderService chunkSender;

    @Captor
    private ArgumentCaptor<BiConsumer<String, String>> handler;

    private final Map<String, PlayerSession> sessions = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        new ChunkUpdateBroadcastListener(messaging, sessionManager, chunkService, chunkSender, new ObjectMapper())
                .subscribeToWorld(WORLD);
        verify(messaging).subscribe(eq(WORLD), eq("c.update"), handler.capture());
        when(sessionManager.getAllSessions()).thenReturn(sessions);
        lenient().when(chunkService.find(any(), any(), eq(0))).thenReturn(Optional.of(new WChunk()));
        lenient()
                .when(chunkService.toTransferObject(any(), any(), eq(0)))
                .thenReturn(ChunkDataTransferObject.builder()
                        .cx(2)
                        .cz(3)
                        .c(new byte[] {1})
                        .build());
    }

    @Test
    void editorsGetTheChunkWithItsDraftsAndPlayersTheStoredOne() throws Exception {
        PlayerSession editor = session("editor", true, true);
        PlayerSession player = session("player", false, true);

        handler.getValue().accept("c.update", "{\"chunkKey\":\"2:3\",\"epoches\":[0]}");

        verify(chunkSender).sendChunks(editor, CHUNK);
        verify(editor, never()).sendMessage(any());
        verify(chunkSender, never()).sendChunks(eq(player), any());
        verify(player).sendMessage(any(BinaryMessage.class));
    }

    @Test
    void ignoresEditorsThatDoNotShowTheChunk() {
        PlayerSession editor = session("editor", true, false);

        handler.getValue().accept("c.update", "{\"chunkKey\":\"2:3\"}");

        verify(chunkSender, never()).sendChunks(eq(editor), any());
    }

    @Test
    void anEditorThatFailsDoesNotStopTheOthers() throws Exception {
        PlayerSession editor = session("editor", true, true);
        PlayerSession player = session("player", false, true);
        doThrow(new IllegalStateException("closed")).when(chunkSender).sendChunks(editor, CHUNK);

        handler.getValue().accept("c.update", "{\"chunkKey\":\"2:3\"}");

        verify(player).sendMessage(any(BinaryMessage.class));
    }

    private PlayerSession session(String id, boolean editor, boolean registered) {
        PlayerSession session = mock(PlayerSession.class);
        lenient().when(session.isAuthenticated()).thenReturn(true);
        lenient().when(session.getWorldId()).thenReturn(WorldId.unchecked(WORLD));
        lenient().when(session.isChunkRegistered(2, 3)).thenReturn(registered);
        lenient().when(session.isEditActor()).thenReturn(editor);
        sessions.put(id, session);
        return session;
    }
}
