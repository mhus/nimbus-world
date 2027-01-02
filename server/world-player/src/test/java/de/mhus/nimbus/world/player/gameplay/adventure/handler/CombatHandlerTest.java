package de.mhus.nimbus.world.player.gameplay.adventure.handler;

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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.EffectProcessor;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.ActiveEffect;
import de.mhus.nimbus.world.shared.gameplay.DamageType;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.region.RItemService;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CombatHandlerTest {

    private static final String SWORD = "sword~a";
    private static final String HELMET = "helmet~a";
    private static final String BOOTS = "boots~a";
    private static final String BROKEN_PLATE = "plate~a";

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final RItemService items = mock(RItemService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final AdventureData data = new AdventureData();
    private final CombatHandler combat = new CombatHandler(gameplay);

    @BeforeEach
    void setUp() {
        data.initDefaults();
        data.setCachedItems(Map.of(
                SWORD, item(SWORD, 1),
                HELMET, item(HELMET, 1),
                BOOTS, item(BOOTS, 1),
                BROKEN_PLATE, item(BROKEN_PLATE, 0)));
        data.setCachedBackpack(PlayerBackpack.builder()
                .wearingItemIds(Map.of(
                        WEARABLE_SLOT.HEAD, HELMET,
                        WEARABLE_SLOT.FEET, BOOTS,
                        WEARABLE_SLOT.BODY, BROKEN_PLATE,
                        WEARABLE_SLOT.RIGHT_HAND_1, SWORD))
                .build());
        when(session.getWorldId()).thenReturn(WorldId.unchecked("r1:w1"));
        when(gameplay.getPlayerItemService()).thenReturn(items);
        when(gameplay.resolveGameMode(session)).thenReturn("PE");
        when(items.wear(anyString(), anyString(), anyDouble())).thenReturn(Optional.of(0.9));
    }

    @Test
    void aHitOnSeveralTargetsGivesAdrenalineOnce() {
        when(gameplay.getEffectProcessor()).thenReturn(new EffectProcessor());

        combat.gainAdrenaline(data, "attack1", CombatHandler.HIT_ADRENALINE);
        combat.gainAdrenaline(data, "attack1", CombatHandler.HIT_ADRENALINE);
        assertThat(data.getAdrenaline()).isEqualTo(5);

        combat.gainAdrenaline(data, "attack2", CombatHandler.HIT_ADRENALINE);
        assertThat(data.getAdrenaline()).isEqualTo(10);
    }

    @Test
    void theDeadAreNotAttacked() {
        data.setDeathTimestamp(1);

        combat.handleIncomingAttack(
                session,
                data,
                VitalDeltaBroadcastMessage.builder()
                        .sourceEntityId("giant")
                        .targetEntityId("@u:c")
                        .physicalAccuracy(1)
                        .damages(Map.of(DamageType.PHYSICAL, 10.0))
                        .build());

        assertThat(data.getAdrenaline()).isZero();
        verify(gameplay, never()).getVitalsHandler();
    }

    @Test
    void anAttackWearsTheWeaponOnce() {
        combat.wearWeapon(session, data, SWORD, "attack1");
        combat.wearWeapon(session, data, SWORD, "attack1");
        combat.wearWeapon(session, data, SWORD, "attack2");
        // an area may still strike after the next attack
        combat.wearWeapon(session, data, SWORD, "attack1");

        verify(items, times(2)).wear(eq("r1"), eq(SWORD), anyDouble());
        assertThat(data.getCachedItems().get(SWORD).getCondition()).isEqualTo(0.9);
        verify(gameplay.getClientService(), times(2)).sendCommand(session, "itemCondition", List.of(SWORD, "0.9"));
    }

    @Test
    void thePlayerIsToldWhenTheWeaponBreaks() {
        when(items.wear(anyString(), anyString(), anyDouble())).thenReturn(Optional.of(0.0));

        combat.wearWeapon(session, data, SWORD, "attack1");

        verify(gameplay.getClientService()).sendNotification(eq(session), anyInt(), any(), any(), any());
    }

    @Test
    void everyWornPieceOfArmorWearsOutOnItsOwn() {
        combat.handleIncomingAttack(
                session,
                data,
                VitalDeltaBroadcastMessage.builder()
                        .sourceEntityId("fox")
                        .targetEntityId("@p:c1")
                        .damage(DamageType.PHYSICAL, 50.0)
                        .physicalAccuracy(1000)
                        .critMultiplier(1)
                        .build());

        verify(items).wear(eq("r1"), eq(HELMET), anyDouble());
        verify(items).wear(eq("r1"), eq(BOOTS), anyDouble());
        verify(items, never()).wear(anyString(), eq(BROKEN_PLATE), anyDouble());
        verify(items, never()).wear(anyString(), eq(SWORD), anyDouble());
    }

    @Test
    void aScrollLosesItsChargeWhenItIsUsedButNotAgainWhenItHits() {
        WItem scroll = attacking("scroll~a", 1.0);
        data.setCachedItems(Map.of("scroll~a", scroll));
        when(items.wear(anyString(), anyString(), anyDouble())).thenReturn(Optional.of(0.0));

        assertThat(combat.useUp(session, data, scroll)).isTrue();
        combat.wearWeapon(session, data, "scroll~a", "attack1");

        verify(items, times(1)).wear("r1", "scroll~a", 1);
        verify(gameplay.getClientService()).sendNotification(eq(session), anyInt(), any(), contains("is empty"), any());
        assertThat(combat.useUp(session, data, scroll)).isFalse();
    }

    @Test
    void oneOfAStackIsUsed() {
        WItem flask = attacking("flask", null);
        when(gameplay.getGameplayService().reduceItem(session, "flask", 1)).thenReturn(true, false);

        assertThat(combat.useUp(session, data, flask)).isTrue();
        assertThat(combat.useUp(session, data, flask)).isFalse();
        verify(items, never()).wear(anyString(), anyString(), anyDouble());
    }

    @Test
    void poisonWorksOnAfterTheHitButDoesNotAddUp() {
        for (int i = 0; i < 2; i++) {
            combat.handleIncomingAttack(
                    session,
                    data,
                    VitalDeltaBroadcastMessage.builder()
                            .sourceEntityId("fox")
                            .targetEntityId("@p:c1")
                            .damage(DamageType.PHYSICAL, 50.0)
                            .physicalAccuracy(1000)
                            .critMultiplier(1)
                            .weaponItemId("flask")
                            .dot("2:1:10:1")
                            .build());
        }

        assertThat(data.getActiveEffects()).singleElement().satisfies(effect -> {
            assertThat(effect.getSource()).isEqualTo("dot:flask");
            assertThat(effect.getValue()).isEqualTo(-2);
        });
    }

    @Test
    void aParalyzedPlayerCannotFightAndTheClientKnows() {
        var effects = new EffectHandler(gameplay);
        when(gameplay.getEffectHandler()).thenReturn(effects);
        assertThat(combat.isKeptFromFighting(session, data)).isFalse();

        combat.handleIncomingAttack(
                session,
                data,
                VitalDeltaBroadcastMessage.builder()
                        .sourceEntityId("witch")
                        .targetEntityId("@p:c1")
                        .damage(DamageType.PHYSICAL, 50.0)
                        .physicalAccuracy(1000)
                        .critMultiplier(1)
                        .hitEffects("paralyze.fight:1:4")
                        .build());
        effects.syncParalysis(session, data);

        assertThat(combat.isKeptFromFighting(session, data)).isTrue();
        verify(gameplay.getClientService(), times(1)).sendCommand(session, "paralyze", List.of("false", "true"));

        effects.endAll(session, data);
        assertThat(combat.isKeptFromFighting(session, data)).isFalse();
        verify(gameplay.getClientService()).sendCommand(session, "paralyze", List.of("false", "false"));
    }

    @Test
    void aRaisedShieldWearsOutEvenIfItTakesTheWholeDamageOrIsNoLongerHeld() {
        raise("old~a", 100);

        attack();

        verify(items).wear(eq("r1"), eq("old~a"), anyDouble());
        assertThat(data.getHealth()).isEqualTo(100);
        assertThat(data.getActiveEffects()).hasSize(1);
    }

    @Test
    void aShieldThatBreaksProtectsNoLonger() {
        raise("old~a", 1);
        when(items.wear(anyString(), anyString(), anyDouble())).thenReturn(Optional.of(0.0));

        attack();

        assertThat(data.getActiveEffects()).isEmpty();
        assertThat(data.getCombatStat("physical.defense").getEffective()).isZero();
        verify(gameplay.getClientService()).sendCommand(session, "effect", List.of("remove", "shield"));
    }

    @Test
    void onlyWhatProtectsAgainstTheDamageWearsOut() {
        WItem cloak = item("cloak~a", 1);
        cloak.setServer(Map.of("effects", "heat.defense:3"));
        data.setCachedItems(Map.of("cloak~a", cloak, HELMET, item(HELMET, 1)));
        data.setCachedBackpack(PlayerBackpack.builder()
                .wearingItemIds(Map.of(WEARABLE_SLOT.BODY, "cloak~a", WEARABLE_SLOT.HEAD, HELMET))
                .build());

        combat.handleIncomingAttack(
                session,
                data,
                VitalDeltaBroadcastMessage.builder()
                        .sourceEntityId("fox")
                        .targetEntityId("@p:c1")
                        .damage(DamageType.HEAT, 5.0)
                        .physicalAccuracy(1000)
                        .critMultiplier(1)
                        .build());

        verify(items).wear(eq("r1"), eq("cloak~a"), anyDouble());
        verify(items, never()).wear(anyString(), eq(HELMET), anyDouble());
    }

    private void raise(String itemId, double defense) {
        when(gameplay.getEffectHandler()).thenReturn(new EffectHandler(gameplay));
        data.setCachedItems(Map.of(itemId, item(itemId, 1)));
        data.setCachedSkills(Map.of());
        data.renewEffects("shield", ActiveEffect.parseAll("physical.defense:" + defense + ":10", "item:" + itemId));
    }

    private void attack() {
        combat.handleIncomingAttack(
                session,
                data,
                VitalDeltaBroadcastMessage.builder()
                        .sourceEntityId("fox")
                        .targetEntityId("@p:c1")
                        .damage(DamageType.PHYSICAL, 5.0)
                        .physicalAccuracy(1000)
                        .critMultiplier(1)
                        .build());
    }

    private static WItem attacking(String itemId, Double condition) {
        return WItem.builder()
                .name(itemId)
                .condition(condition)
                .server(Map.of("action", "attack"))
                .build();
    }

    private static WItem item(String itemId, double condition) {
        return WItem.builder().name(itemId).condition(condition).build();
    }
}
