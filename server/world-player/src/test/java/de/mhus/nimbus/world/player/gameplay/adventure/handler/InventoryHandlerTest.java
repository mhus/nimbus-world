package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.BasicGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InventoryHandlerTest {

    private static final String SWORD = "sword~a";
    private static final String SHIELD = "shield~a";

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final RCharacterService characters = mock(RCharacterService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final AdventureData data = new AdventureData();
    private final InventoryHandler inventory = new InventoryHandler(gameplay);

    @BeforeEach
    void setUp() {
        data.initDefaults();
        data.setCachedCharacterDocId("c1");
        data.setCachedItems(Map.of(
                SWORD, WItem.builder().name(SWORD).build(),
                SHIELD, WItem.builder().name(SHIELD).build()));
        data.setCachedShortcuts(Hands.withDefaultShortcuts(Map.of()));
        data.setCachedBackpack(PlayerBackpack.builder()
                .wearingItemIds(Map.of(WEARABLE_SLOT.LEFT_HAND_1, SWORD, WEARABLE_SLOT.RIGHT_HAND_2, SHIELD))
                .build());
        when(session.getGameplayData()).thenReturn(data);
        when(gameplay.getCharacterService()).thenReturn(characters);
        when(characters.setActiveHandPair(anyString(), anyInt())).thenReturn(true);
    }

    @Test
    void theMouseButtonsUseTheActiveHandsAndTheFistIfTheyAreEmpty() {
        assertThat(inventory.resolveShortcutItemId(session, "click0")).isEqualTo(SWORD);
        assertThat(inventory.resolveShortcutItemId(session, "click2")).isEqualTo(BasicGameplay.FIST_ITEM_ID);

        data.getCachedBackpack().setActiveHandPair(2);

        assertThat(inventory.resolveShortcutItemId(session, "click0")).isEqualTo(BasicGameplay.FIST_ITEM_ID);
        assertThat(inventory.resolveShortcutItemId(session, "click2")).isEqualTo(SHIELD);
    }

    @Test
    void switchingTheHandsTakesAMoment() {
        long now = System.currentTimeMillis();

        inventory.switchHands(session, data);
        inventory.switchHands(session, data);

        verify(characters, times(1)).setActiveHandPair("c1", 2);
        verify(gameplay.getClientService(), times(1)).sendCommand(session, "ShortcutModified", List.of());
        assertThat(data.getNextAttackAllowed()).isGreaterThan(now);
    }
}
