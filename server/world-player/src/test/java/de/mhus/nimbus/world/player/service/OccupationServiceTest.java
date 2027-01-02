package de.mhus.nimbus.world.player.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.redis.EntityStatusPublisher;
import de.mhus.nimbus.world.shared.world.ItemPlacementService;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class OccupationServiceTest {

    private final ClientService clientService = mock(ClientService.class);
    private final EntityStatusPublisher statusPublisher = mock(EntityStatusPublisher.class);
    private final OccupationService service = new OccupationService(
            mock(ItemPlacementService.class),
            mock(WEntityModelService.class),
            statusPublisher,
            clientService,
            mock(PlayerService.class));
    private final PlayerSession session = mock(PlayerSession.class, Mockito.CALLS_REAL_METHODS);

    @BeforeEach
    void setUp() {
        Mockito.doReturn(WorldId.unchecked("r1:w1")).when(session).getWorldId();
        Mockito.doReturn("@u:c").when(session).getEntityId();
        Mockito.doReturn(true).when(session).isAuthenticated();
    }

    @Test
    void theOwnModelIsBackAfterTheShape() {
        service.setShape(session, "giant");
        service.setShape(session, "giant");
        service.setShape(session, null);

        var order = inOrder(clientService);
        order.verify(clientService).sendCommand(session, "overlayModel", List.of("giant"));
        order.verify(clientService).sendCommand(session, "overlayModel", List.of());
        verifyNoMoreInteractions(clientService);
    }

    @Test
    void theShapeIsSeenAgainAfterTheRide() {
        session.setOccupiedModelId("horse");

        service.setShape(session, "giant");
        assertThat(session.getOverlayModelId()).isEqualTo("horse");
        verify(clientService, never()).sendCommand(eq(session), any(), any(List.class));

        assertThat(service.release(session)).isTrue();
        verify(clientService).sendCommand(session, "overlayModel", List.of("giant"));
        assertThat(service.release(session)).isFalse();
        assertThat(session.getOverlayModelId()).isEqualTo("giant");
    }
}
