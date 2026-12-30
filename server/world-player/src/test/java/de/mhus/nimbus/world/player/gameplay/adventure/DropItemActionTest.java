package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DropItemActionTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1::i-a");
    private static final Map<String, String> PEDESTAL =
            Map.of("action", "drop.item", "logic", "state.shrine.west = '{item}'");

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final PlayerSession session = mock(PlayerSession.class);
    private final DropItemAction action = new DropItemAction(gameplay);

    @BeforeEach
    void setUp() {
        when(session.getWorldId()).thenReturn(WORLD);
        when(gameplay.getChunkService().getServerInfo(any(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(Optional.empty());
    }

    @Test
    void firesTheNameOfTheDroppedItem() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn("moon");
        when(gameplay.getItemService().findByItemId(WORLD, "moon"))
                .thenReturn(Optional.of(WItem.builder().name("moon").build()));
        when(gameplay.getItemPositionService().getItemAt(any(), anyInt(), anyInt(), anyInt(), anyInt()))
                .thenReturn(Optional.empty());
        when(gameplay.getGameplayService().reduceItem(session, "moon", 1)).thenReturn(true);

        assertThat(drop()).isTrue();

        verify(gameplay).fireLogicEffect(session, PEDESTAL, Map.of("item", "moon"));
    }

    @Test
    void firesNothingIfThePlaceIsOccupied() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn("moon");
        when(gameplay.getItemService().findByItemId(WORLD, "moon"))
                .thenReturn(Optional.of(WItem.builder().name("moon").build()));

        assertThat(drop()).isFalse();

        verify(gameplay, never()).fireLogicEffect(any(), any(), any());
    }

    @Test
    void firesAnEmptyNameWhenTheItemIsTakenAway() {
        pedestalAt(5, 9, 5, PEDESTAL);

        action.onItemTaken(session, 5, 10, 5);

        verify(gameplay).fireLogicEffect(session, PEDESTAL, Map.of("item", ""));
    }

    @Test
    void ignoresBlocksWhoseItemsLieSomewhereElse() {
        pedestalAt(5, 11, 5, PEDESTAL); // Its items lie above it

        action.onItemTaken(session, 5, 10, 5);

        verify(gameplay, never()).fireLogicEffect(any(), any(), any());
    }

    @Test
    void doesNotRepeatLogicWithoutTheItem() {
        pedestalAt(5, 9, 5, Map.of("action", "drop.item", "logic", "state.shrine.used = true"));

        action.onItemTaken(session, 5, 10, 5);

        verify(gameplay, never()).fireLogicEffect(any(), any(), any());
    }

    private boolean drop() {
        return action.handleBlockAction(session, 5, 9, 5, null, null, "drop.item", null, "interact", "key1", PEDESTAL);
    }

    private void pedestalAt(int x, int y, int z, Map<String, String> serverInfo) {
        when(gameplay.getChunkService().getServerInfo(eq(WORLD), eq(x), eq(y), eq(z), anyInt()))
                .thenReturn(Optional.of(serverInfo));
    }
}
