package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.CombatHandler;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.EffectHandler;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.InventoryHandler;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.SerializationHandler;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EffectActionTest {

    private static final Map<String, String> HAND = Map.of("wearingSlot", "HAND");

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final PlayerSession session = mock(PlayerSession.class);
    private final AdventureData data = new AdventureData();
    private final EffectAction action = new EffectAction(gameplay);

    @BeforeEach
    void setUp() {
        data.initDefaults();
        data.setCachedItems(new HashMap<>());
        add(item("wood~a", HAND, 1.0, Map.of("effects", "physical.defense:50:10", "effect_key", "shield")));
        add(item("iron~a", HAND, 1.0, Map.of("effects", "physical.defense:70:10", "effect_key", "shield")));
        add(item("stoneskin", Map.of(), null, Map.of("effects", "physical.defense:5:20")));
        add(item("heal", Map.of(), null, Map.of("effects", "health.regen:5:20", "effect_target", "target")));
        add(item(
                "giant",
                Map.of(),
                null,
                Map.of(
                        "effects", "shape:1:15,physical.damagePercent:1:15",
                        "overlayModelId", "bone_giant",
                        "cost", "adrenaline:100")));
        data.setCachedBackpack(PlayerBackpack.builder()
                .itemIds(new HashMap<>(Map.of("stoneskin", 1, "heal", 1, "giant", 1)))
                .wearingItemIds(Map.of(
                        WEARABLE_SLOT.RIGHT_HAND_1, "wood~a",
                        WEARABLE_SLOT.RIGHT_HAND_2, "iron~a"))
                .build());
        when(session.getGameplayData()).thenReturn(data);
        when(gameplay.getInventoryHandler()).thenReturn(new InventoryHandler(gameplay));
        when(gameplay.getEffectHandler()).thenReturn(new EffectHandler(gameplay));
        when(gameplay.getCombatHandler()).thenReturn(new CombatHandler(gameplay));
        when(gameplay.getGameplayService().reduceItem(eq(session), any(), anyInt()))
                .thenReturn(true);
    }

    @Test
    void theShieldOfTheOtherHandsReplacesTheFirstOne() {
        assertThat(use("wood~a")).isTrue();
        assertThat(defense()).isEqualTo(50);
        verify(gameplay.getClientService())
                .sendCommand(session, "effect", List.of("add", "wood~a.png", "10000", "wood~a", "shield"));
        assertThat(use("iron~a")).isFalse();

        data.getCachedBackpack().setActiveHandPair(2);
        assertThat(defense()).isEqualTo(50);
        assertThat(use("iron~a")).isTrue();

        assertThat(defense()).isEqualTo(70);
        assertThat(data.getActiveEffects()).hasSize(1);
        verify(gameplay.getGameplayService(), never()).reduceItem(any(), any(), anyInt());
    }

    @Test
    void aShieldIsRaisedNoMatterWhatIsAimedAt() {
        when(gameplay.resolveShortcutItemId(session, "click2", null)).thenReturn("wood~a");

        assertThat(action.handleEntityAction(
                        session, WEntity.builder().name("fox").build(), "fireShortcut", "effect", "click2", null))
                .isTrue();
        assertThat(defense()).isEqualTo(50);
        assertThat(action.handleBlockAction(
                        session, 1, 2, 3, null, null, "effect", null, "fireShortcut", "click2", Map.of()))
                .isTrue();
        assertThat(data.getActiveEffects()).hasSize(1);
    }

    @Test
    void aBrokenShieldCannotBeRaised() {
        data.getCachedItems().get("wood~a").setCondition(0.0);

        assertThat(use("wood~a")).isFalse();
        assertThat(defense()).isZero();
    }

    @Test
    void aSpellIsUsedUpAndAddsToTheShield() {
        use("wood~a");
        assertThat(use("stoneskin")).isTrue();

        assertThat(defense()).isEqualTo(55);
        verify(gameplay.getGameplayService()).reduceItem(session, "stoneskin", 1);
    }

    @Test
    void anEffectForOthersGoesToTheTarget() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn("heal");

        assertThat(action.handlePlayerAction(session, "@b:c", "effect", "key1", 0L, null))
                .isTrue();

        assertThat(data.getActiveEffects())
                .singleElement()
                .satisfies(effect -> assertThat(effect.getTargetEntityId()).isEqualTo("@b:c"));
    }

    @Test
    void adrenalineTurnsThePlayerIntoAGiantForAWhile() {
        data.getVital("adrenaline").setCurrent(99);
        assertThat(use("giant")).isFalse();
        assertThat(data.getActiveEffects()).isEmpty();
        assertThat(data.getVitalCurrent("adrenaline")).isEqualTo(99);
        verify(gameplay.getGameplayService(), never()).reduceItem(any(), any(), anyInt());
        verify(gameplay.getClientService())
                .sendNotification(eq(session), eq(0), eq(""), contains("Not enough adrenaline"), any());

        data.getVital("adrenaline").setCurrent(100);
        assertThat(use("giant")).isTrue();

        assertThat(data.getVitalCurrent("adrenaline")).isZero();
        assertThat(data.getCombatStat("physical.damage").getEffective()).isEqualTo(10);
        assertThat(data.getShapeModelId()).isEqualTo("bone_giant");
        verify(gameplay.getOccupationService()).setShape(session, "bone_giant");

        data.getActiveEffects().forEach(effect -> effect.setDuration(0));
        gameplay.getEffectHandler().syncShape(session, data);
        verify(gameplay.getOccupationService()).setShape(session, null);
    }

    @Test
    void aSpellWithoutWearIsNeverEmpty() {
        add(item("rune~a", Map.of(), 1.0, Map.of("effects", "physical.defense:5:20", "wear", "0")));
        data.getCachedBackpack().getItemIds().put("rune~a", 1);

        assertThat(use("rune~a")).isTrue();
        assertThat(use("rune~a")).isTrue();

        assertThat(defense()).isEqualTo(5);
        verify(gameplay, never()).getPlayerItemService();
    }

    @Test
    void theShapeIsStillThereAfterANewLogin() {
        data.getVital("adrenaline").setCurrent(100);
        use("giant");

        var handler = new SerializationHandler(gameplay);
        AdventureData restored = new AdventureData();
        restored.initDefaults();
        handler.restoreData(restored, handler.serializeData(session, data));

        assertThat(restored.getShapeModelId()).isEqualTo("bone_giant");
    }

    @Test
    void aPlaceCanHaveItsPriceToo() {
        Map<String, String> altar = Map.of("effects", "physical.defense:5:20", "cost", "mana:30");
        data.getVital("mana").setCurrent(40);

        for (int i = 0; i < 2; i++) {
            action.handleBlockAction(session, 1, 2, 3, null, null, "effect", null, "interact", null, altar);
        }

        assertThat(data.getVitalCurrent("mana")).isEqualTo(10);
        assertThat(defense()).isEqualTo(5);
    }

    private boolean use(String itemId) {
        return action.handleItemAction(session, data.getCachedItems().get(itemId), "effect", null);
    }

    private double defense() {
        return data.getCombatStat("physical.defense").getEffective();
    }

    private void add(WItem item) {
        data.getCachedItems().put(item.getName(), item);
    }

    private static WItem item(
            String itemId, Map<String, String> parameters, Double condition, Map<String, String> server) {
        Map<String, String> properties = new HashMap<>(server);
        properties.put("action", "effect");
        return WItem.builder()
                .name(itemId)
                .condition(condition)
                .server(properties)
                .publicData(Item.builder()
                        .title(itemId)
                        .texture(itemId + ".png")
                        .parameters(parameters)
                        .build())
                .build();
    }
}
