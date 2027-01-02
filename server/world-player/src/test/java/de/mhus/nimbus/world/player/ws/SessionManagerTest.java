package de.mhus.nimbus.world.player.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.PlayerData;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.readiness.WebSocketSessionTracker;
import de.mhus.nimbus.world.player.service.ClientService;
import de.mhus.nimbus.world.player.service.OccupationService;
import de.mhus.nimbus.world.player.service.PlayerService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.redis.EntityStatusPublisher;
import de.mhus.nimbus.world.shared.world.ItemPlacementService;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

class SessionManagerTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1::i1");
    private static final Vector3 STABLE = Vector3.builder().x(1).y(2).z(3).build();
    private static final Vector3 PLAYER = Vector3.builder().x(50).y(2).z(3).build();

    private final ItemPlacementService items = mock(ItemPlacementService.class);
    private final WorldClientService worldClient = mock(WorldClientService.class);
    private SessionManager manager;
    private PlayerSession session;

    @BeforeEach
    void setUp() {
        manager = new SessionManager(
                mock(de.mhus.nimbus.world.shared.session.WSessionService.class),
                mock(de.mhus.nimbus.shared.utils.LocationService.class),
                worldClient,
                mock(de.mhus.nimbus.world.shared.world.WWorldService.class),
                mock(de.mhus.nimbus.world.shared.world.WWorldInstanceService.class));
        ReflectionTestUtils.setField(
                manager,
                "sessionClosedConsumers",
                List.of(new OccupationService(
                        items,
                        mock(WEntityModelService.class),
                        mock(EntityStatusPublisher.class),
                        mock(ClientService.class),
                        mock(PlayerService.class))));

        WebSocketSession webSocket = mock(WebSocketSession.class);
        when(webSocket.getId()).thenReturn("ws1");
        session = manager.createSession(webSocket);
        session.setSessionId("s1");
        session.setWorldId(WORLD);
        PlayerData player = mock(PlayerData.class, RETURNS_DEEP_STUBS);
        when(player.character().getPublicData().getPlayerId()).thenReturn("u1:hero");
        session.setPlayer(player);
        session.setStatus(PlayerSession.SessionStatus.AUTHENTICATED);
        session.setLastPosition(PLAYER);
        session.setOccupiedItemId("horse");
        session.setOccupiedModelId("horse-model");
        session.setOccupiedItemRef(
                ItemBlockRef.builder().name("horse").position(STABLE).build());
    }

    @Test
    void theMountStaysInTheWorldWhenThePlayerLeaves() {
        manager.removeSession("ws1");

        // before the instance may be cleaned up
        var order = inOrder(items, worldClient);
        order.verify(items).putOnTop(eq(WORLD), any(), anyInt());
        order.verify(worldClient).notifySessionClosed(WORLD.getId(), "@u1:hero");
        assertThat(session.getOccupiedItemId()).isNull();
        assertThat(session.getStatus()).isEqualTo(PlayerSession.SessionStatus.CLOSED);
    }

    @Test
    void theMountReturnsToItsOldPlaceIfThePositionIsUnknown() {
        session.setLastPosition(null);
        ItemBlockRef mount = session.getOccupiedItemRef();

        manager.removeSession("ws1");

        verify(items).putOnTop(WORLD, mount, 0);
        assertThat(mount.getPosition()).isEqualTo(STABLE);
    }

    @Test
    void thePlayerKeepsTheMountIfThereIsNoRoom() {
        doThrow(new IllegalStateException("full")).when(items).putOnTop(any(), any(), anyInt());

        manager.removeSession("ws1");

        assertThat(session.getOccupiedItemId()).isEqualTo("horse");
    }

    @Test
    void aBrokenConnectionEndsLikeAnyOther() throws Exception {
        WebSocketSession webSocket = mock(WebSocketSession.class);
        when(webSocket.getId()).thenReturn("ws1");
        WorldWebSocketHandler handler =
                new WorldWebSocketHandler(mock(WebSocketSessionTracker.class), manager, mock(MessageRouter.class));

        handler.handleTransportError(webSocket, new java.io.IOException("Broken pipe"));
        handler.afterConnectionClosed(webSocket, CloseStatus.GOING_AWAY);

        verify(items).putOnTop(eq(WORLD), any(), anyInt());
        verify(worldClient, times(1)).notifySessionClosed(WORLD.getId(), "@u1:hero");
    }
}
