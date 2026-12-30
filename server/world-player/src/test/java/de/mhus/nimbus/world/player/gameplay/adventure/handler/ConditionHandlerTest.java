package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.service.GameplayService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConditionHandlerTest {

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class);
    private final GameplayService gameplayService = mock(GameplayService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final ConditionHandler handler = new ConditionHandler(gameplay);

    @Test
    void aLockedBlockNeedsItsKey() {
        when(gameplay.getGameplayService()).thenReturn(gameplayService);
        when(gameplayService.findItemsByEffect(any(), eq("key")))
                .thenReturn(
                        List.of(WItem.builder().server(Map.of("keyId", "mill")).build()));

        assertThat(handler.isPlayerCondition(Map.of("condition", "key"))).isTrue();
        assertThat(handler.canUseBlock(session, 1, 2, 3, Map.of("condition", "key", "keyId", "mill")))
                .isTrue();
        assertThat(handler.canUseBlock(session, 1, 2, 3, Map.of("condition", "key", "keyId", "barn")))
                .isFalse();
    }

    @Test
    void anExpressionIsLeftToTheLogicMachine() {
        Map<String, String> serverInfo = Map.of("condition", "state.gate.open == true");

        assertThat(handler.isPlayerCondition(serverInfo)).isFalse();
        assertThat(handler.canUseBlock(session, 1, 2, 3, serverInfo)).isTrue();
    }
}
