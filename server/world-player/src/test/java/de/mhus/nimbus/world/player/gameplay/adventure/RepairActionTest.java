package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.region.RItemService;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RepairActionTest {

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final RItemService items = mock(RItemService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final RepairAction action = new RepairAction(gameplay);

    @BeforeEach
    void setUp() {
        AdventureData data = new AdventureData();
        data.initDefaults();
        data.setCachedCharacterDocId("c1");
        data.setCachedItems(Map.of(
                "sword~a", item("sword~a", "weapon", 0.0),
                "helmet~a", item("helmet~a", "armor", 0.5),
                "lost~a", item("lost~a", "weapon", 0.5),
                "scroll~a", item("scroll~a", "scroll", 0.0),
                "wood", item("wood", "material", null)));
        when(session.getGameplayData()).thenReturn(data);
        when(session.getWorldId()).thenReturn(WorldId.unchecked("r1:w1"));
        when(gameplay.getPlayerItemService()).thenReturn(items);
        when(gameplay.getInventoryHandler().hasItem(any(), anyString()))
                .thenAnswer(call -> !"lost~a".equals(call.getArgument(1)));
        when(items.repair(anyString(), anyString(), anyDouble())).thenReturn(Optional.of(1.0));
    }

    @Test
    void everythingThePlayerCarriesIsRepaired() {
        assertThat(use(Map.of("restore_all", "80"))).isTrue();

        verify(items).repair("r1", "sword~a", 0.8);
        verify(items).repair("r1", "helmet~a", 0.8);
        verify(items, never()).repair(any(), eq("lost~a"), anyDouble());
        verify(items, never()).repair(any(), eq("wood"), anyDouble());
        verify(gameplay.getCombatHandler()).sendCondition(session, "sword~a", 1.0);
    }

    @Test
    void aSmithForArmorLeavesWeaponsAlone() {
        assertThat(use(Map.of("restore_armor", "100"))).isTrue();

        verify(items).repair("r1", "helmet~a", 1.0);
        verify(items, never()).repair(any(), eq("sword~a"), anyDouble());
    }

    @Test
    void aPlaceOfMagicOnlyChargesScrolls() {
        assertThat(use(Map.of("restore_scroll", "100"))).isTrue();

        verify(items).repair("r1", "scroll~a", 1.0);
        verify(items, never()).repair(any(), eq("sword~a"), anyDouble());
        verify(gameplay.getClientService())
                .sendNotification(eq(session), anyInt(), any(), contains("Recharged"), any());
    }

    private boolean use(Map<String, String> serverInfo) {
        return action.handleBlockAction(session, 0, 0, 0, "b", null, "repair", null, "interact", null, serverInfo);
    }

    private static WItem item(String itemId, String type, Double condition) {
        return WItem.builder()
                .name(itemId)
                .condition(condition)
                .publicData(Item.builder().type(type).build())
                .build();
    }
}
