package de.mhus.nimbus.world.shared.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ActivePlayerServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");

    @Mock
    private WSessionService sessionService;

    @Mock
    private WPlayerSessionService playerSessionService;

    @Mock
    private WWorldInstanceService instanceService;

    @InjectMocks
    private ActivePlayerService service;

    @Test
    void listsRunningPlayersWithEpochAndLastKnownPosition() {
        WSession agent = session("agent", "ymir:Mist", WSessionStatus.RUNNING);
        agent.setServiceSession(true);
        when(sessionService.findAll())
                .thenReturn(List.of(
                        session("idle", "ymir:Mist::i-1", WSessionStatus.RUNNING),
                        session("editor", "ymir:Mist::e-2", WSessionStatus.RUNNING),
                        session("gone", "ymir:Mist", WSessionStatus.CLOSED),
                        agent));
        when(instanceService.findByInstanceIdWithValidation("ymir:Mist::e-2"))
                .thenReturn(Optional.of(WWorldInstance.builder().epoch(2).build()));
        when(instanceService.findByInstanceIdWithValidation("ymir:Mist::i-1"))
                .thenReturn(Optional.of(WWorldInstance.builder().epoch(1).build()));
        when(sessionService.getPosition("editor"))
                .thenReturn(Optional.of(WSessionPosition.builder()
                        .x(1.5)
                        .y(70.0)
                        .z(-3.0)
                        .yaw(-90.0)
                        .updatedAt(NOW)
                        .build()));
        when(sessionService.getPosition("idle")).thenReturn(Optional.empty());
        when(playerSessionService.loadSession("ymir:Mist::i-1", "idle"))
                .thenReturn(Optional.of(WPlayerSession.builder()
                        .position(Vector3.builder().x(7).y(8).z(9).build())
                        .updatedAt(NOW.minusSeconds(600))
                        .build()));

        var players = service.findActivePlayers();

        assertThat(players)
                .containsExactly(
                        new ActivePlayerService.ActivePlayer(
                                "editor",
                                "EDITOR",
                                "ymir:Mist",
                                "ymir:Mist::e-2",
                                2,
                                true,
                                new ActivePlayerService.Position(1.5, 70, -3, 270.0, NOW)),
                        new ActivePlayerService.ActivePlayer(
                                "idle",
                                "EDITOR",
                                "ymir:Mist",
                                "ymir:Mist::i-1",
                                1,
                                false,
                                new ActivePlayerService.Position(7, 8, 9, null, NOW.minusSeconds(600))));
    }

    private static WSession session(String id, String worldId, WSessionStatus status) {
        return WSession.builder()
                .id(id)
                .playerId(id)
                .worldId(worldId)
                .actor("EDITOR")
                .status(status)
                .build();
    }
}
