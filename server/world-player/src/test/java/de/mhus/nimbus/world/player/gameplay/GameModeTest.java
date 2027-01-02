package de.mhus.nimbus.world.player.gameplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class GameModeTest {

    @Test
    void theSameHexCanHaveAnotherModeInTheNextEpoch() {
        WHexGridService hexGridService = mock(WHexGridService.class);
        when(hexGridService.findByWorldIdAndPosition(any(), any(), eq(0))).thenReturn(mode("E"));
        when(hexGridService.findByWorldIdAndPosition(any(), any(), eq(1))).thenReturn(mode("PE"));
        AdventureGameplay gameplay = new AdventureGameplay();
        ReflectionTestUtils.setField(gameplay, "hexGridService", hexGridService);
        PlayerSession session = new PlayerSession(null);
        session.setWorldId(WorldId.unchecked("earth:town::abc"));
        session.setHexGridSize(400);
        session.setLastPosition(Vector3.builder().x(1).y(64).z(1).build());

        assertThat(gameplay.resolveGameMode(session)).isEqualTo("E");
        assertThat(gameplay.resolveGameMode(session)).isEqualTo("E");
        verify(hexGridService, times(1)).findByWorldIdAndPosition(any(), any(), eq(0));

        session.setEpoch(1);

        assertThat(gameplay.resolveGameMode(session)).isEqualTo("PE");
    }

    private static Optional<WHexGrid> mode(String gameMode) {
        return Optional.of(
                WHexGrid.builder().parameters(Map.of("gameMode", gameMode)).build());
    }
}
