package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.EffectHandler;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.InventoryHandler;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BuffActionTest {

    private static final String KEY = "key1";

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final PlayerSession session = mock(PlayerSession.class);
    private final AdventureData data = new AdventureData();
    private final BuffAction action = new BuffAction(gameplay);

    @BeforeEach
    void setUp() {
        data.initDefaults();
        data.getVital("health").setCurrent(10);
        data.setCachedItems(Map.of(
                "potion",
                        item("potion", Map.of("action", "buff", "health", "20", "max_health", "30", "duration", "60")),
                "sword", item("sword", Map.of("action", "attack", "health", "20"))));
        data.setCachedBackpack(PlayerBackpack.builder()
                .itemIds(Map.of("potion", 3, "sword", 1))
                .build());
        when(session.getGameplayData()).thenReturn(data);
        when(gameplay.getInventoryHandler()).thenReturn(new InventoryHandler(gameplay));
        when(gameplay.getEffectHandler()).thenReturn(new EffectHandler(gameplay));
        when(gameplay.resolveShortcutItemId(session, KEY, null)).thenReturn("potion");
        when(gameplay.getGameplayService().reduceItem(session, "potion", 1)).thenReturn(true);
    }

    @Test
    void aPotionIsDrunkNoMatterWhatIsAimedAt() {
        assertThat(useOnBlock()).isTrue();
        assertThat(data.getHealth()).isEqualTo(30);
        assertThat(action.handleEntityAction(
                        session, WEntity.builder().name("fox").build(), "fireShortcut", "buff", KEY, null))
                .isTrue();
        assertThat(action.handlePlayerAction(session, "@b:c", "buff", KEY, 0L, null))
                .isTrue();

        assertThat(data.getHealth()).isEqualTo(70);
        verify(gameplay.getGameplayService(), times(3)).reduceItem(session, "potion", 1);
        // the same potion starts anew and does not add up
        assertThat(data.getActiveEffects()).hasSize(1);
    }

    @Test
    void whatThePlayerDoesNotHaveOrIsNoBuffIsNotUsed() {
        when(gameplay.resolveShortcutItemId(session, KEY, null)).thenReturn("sword");
        assertThat(useOnBlock()).isFalse();

        when(gameplay.resolveShortcutItemId(session, KEY, null)).thenReturn("potion");
        data.setCachedBackpack(new PlayerBackpack());
        assertThat(useOnBlock()).isFalse();

        assertThat(data.getHealth()).isEqualTo(10);
        verify(gameplay.getGameplayService(), never()).reduceItem(any(), any(), anyInt());
    }

    private boolean useOnBlock() {
        return action.handleBlockAction(
                session, 1, 2, 3, null, null, "buff", null, "fireShortcut", KEY, Map.of("action", "door"));
    }

    private static WItem item(String itemId, Map<String, String> server) {
        return WItem.builder().name(itemId).server(server).build();
    }
}
