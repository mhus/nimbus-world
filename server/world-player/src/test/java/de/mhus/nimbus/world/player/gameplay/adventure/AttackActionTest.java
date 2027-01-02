package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.AreaTiming;
import de.mhus.nimbus.world.shared.gameplay.DamageType;
import de.mhus.nimbus.world.shared.gameplay.WeaponRange;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AttackActionTest {

    private static final String SWORD = "iron_sword~a1";

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final PlayerSession session = mock(PlayerSession.class);

    @BeforeEach
    void setUp() {
        when(session.getWorldId()).thenReturn(WorldId.unchecked("r1:w1::i-a"));
        AdventureData unarmed = new AdventureData();
        unarmed.initDefaults();
        when(session.getGameplayData()).thenReturn(unarmed);
        when(gameplay.isAttackAllowed(session, "fox")).thenReturn(true);
        when(gameplay.getInventoryHandler().hasItem(any(), any())).thenReturn(true);
        when(gameplay.getCombatHandler().canPay(any(), any(), any()))
                .thenAnswer(call -> ((AdventureData) call.getArgument(1)).findUnpayable(call.getArgument(2)) == null);
    }

    @Test
    void bareFistsNeedNoWeapon() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn(AdventureGameplay.FIST_ITEM_ID);

        assertThat(attack()).isTrue();

        assertThat(published().damageOf(DamageType.PHYSICAL)).isEqualTo(5);
    }

    @Test
    void theTargetLearnsHowFarTheAttackReaches() {
        Vector3 position = Vector3.builder().x(1.0).y(64.0).z(2.0).build();
        when(session.getLastPosition()).thenReturn(position);
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn(AdventureGameplay.FIST_ITEM_ID);

        attack();

        assertThat(published().getSourcePosition()).isEqualTo(position);
        assertThat(published().getWeaponRange()).isEqualTo(WeaponRange.FIST);
    }

    @Test
    void theWeaponInTheHandCounts() {
        sword(1.0);

        assertThat(attack()).isTrue();

        assertThat(published().damageOf(DamageType.PHYSICAL)).isEqualTo(17);
        assertThat(published().getPhysicalAccuracy()).isCloseTo(0.8, within(0.001));
        assertThat(published().getWeaponItemId()).isEqualTo(SWORD);
        assertThat(published().getAttackId()).isNotBlank();
    }

    @Test
    void aWornWeaponHitsAsOftenButNotAsHard() {
        sword(0.5);

        assertThat(attack()).isTrue();

        assertThat(published().damageOf(DamageType.PHYSICAL)).isEqualTo(5 + 12 * 0.75);
        assertThat(published().getPhysicalAccuracy()).isCloseTo(0.8, within(0.001));
    }

    @Test
    void theElementsOfAWeaponComeAlongWithThePhysicalHit() {
        weapon(Map.of("action", "attack", "effects", "heat.damage:4,magical.damage:3"), 1);

        assertThat(attack()).isTrue();

        assertThat(published().damageOf(DamageType.PHYSICAL)).isEqualTo(5);
        assertThat(published().damageOf(DamageType.HEAT)).isEqualTo(4);
        assertThat(published().damageOf(DamageType.MAGICAL)).isZero();
        assertThat(published().getMagicalAccuracy()).isZero();
    }

    @Test
    void aMagicalWeaponCanHaveNothingButAnElement() {
        weapon(Map.of("action", "attack", "damageType", "magical", "effects", "cold.damage:8"), 1);

        assertThat(attack()).isTrue();

        assertThat(published().damageOf(DamageType.PHYSICAL)).isZero();
        assertThat(published().damageOf(DamageType.COLD)).isEqualTo(8);
        assertThat(published().getMagicalAccuracy()).isCloseTo(0.7, within(0.001));
    }

    @Test
    void aBrokenWeaponIsUselessAndThePlayerIsToldOnce() {
        sword(0);

        assertThat(attack()).isFalse();
        assertThat(attack()).isFalse();

        verify(gameplay.getVitalDeltaPublisher(), never()).publishAttack(any(VitalDeltaBroadcastMessage.class));
        verify(gameplay.getCombatHandler(), times(1)).notifyBroken(eq(session), any());
    }

    @Test
    void aWeaponCanCostManaToo() {
        weapon(Map.of("cost", "mana:30", "effects", "physical.damage:12"), 1);
        AdventureData data = (AdventureData) session.getGameplayData();
        data.getVital("mana").setCurrent(40);

        assertThat(attack()).isTrue();
        assertThat(data.getVitalCurrent("mana")).isEqualTo(10);

        data.setNextAttackAllowed(0);
        assertThat(attack()).isFalse();
        assertThat(data.getVitalCurrent("mana")).isEqualTo(10);
    }

    @Test
    void aWeaponThatIsGoneCanNotBeUsed() {
        sword(1.0);
        when(gameplay.getInventoryHandler().hasItem(any(), eq(SWORD))).thenReturn(false);

        assertThat(attack()).isFalse();
    }

    @Test
    void aWeaponThatIsOnlyCarriedShowsAStopSign() {
        sword(1.0);
        ((AdventureData) session.getGameplayData()).getCachedBackpack().setActiveHandPair(2);

        assertThat(attack()).isFalse();

        verify(gameplay.getVitalDeltaPublisher(), never()).publishAttack(any(VitalDeltaBroadcastMessage.class));
        verify(gameplay.getInventoryHandler()).sendNotHeld(session);
    }

    @Test
    void aFlaskIsThrownOutOfTheBackpackAndUsedUp() {
        WItem flask = flask();
        when(gameplay.getCombatHandler().useUp(any(), any(), eq(flask))).thenReturn(true);

        assertThat(attack()).isTrue();

        assertThat(published().getDot()).isEqualTo("2:1:10:1");
        verify(gameplay.getCombatHandler()).useUp(any(), any(), eq(flask));
    }

    @Test
    void thereIsNoAttackWithoutAFlask() {
        WItem flask = flask();
        when(gameplay.getCombatHandler().useUp(any(), any(), eq(flask))).thenReturn(false);

        assertThat(attack()).isFalse();

        verify(gameplay.getVitalDeltaPublisher(), never()).publishAttack(any(VitalDeltaBroadcastMessage.class));
    }

    @Test
    void areaWeaponHitsWhereItIsAimedAt() {
        WItem staff = areaWeapon("E");

        assertThat(new AttackAction(gameplay).handleItemAction(session, staff, "attack", target(4)))
                .isTrue();

        var attack = ArgumentCaptor.forClass(VitalDeltaBroadcastMessage.class);
        verify(gameplay.getVitalDeltaPublisher())
                .publishAreaAttack(attack.capture(), eq(new AreaTiming(2, 0, 0.5)), eq(false), eq(true));
        assertThat(attack.getValue().getRadius()).isEqualTo(3);
        assertThat(attack.getValue().getCenter().getX()).isEqualTo(4);
    }

    @Test
    void areaWeaponNeedsAPlaceInRange() {
        WItem staff = areaWeapon("PE");

        assertThat(new AttackAction(gameplay).handleItemAction(session, staff, "attack", target(40)))
                .isFalse();
        assertThat(new AttackAction(gameplay).handleItemAction(session, staff, "attack", null))
                .isFalse();
    }

    @Test
    void areaWeaponIsUselessInAPeacefulPlace() {
        WItem staff = areaWeapon("");

        assertThat(new AttackAction(gameplay).handleItemAction(session, staff, "attack", target(4)))
                .isFalse();
    }

    @Test
    void otherWeaponsNeedATarget() {
        WItem sword = WItem.builder().name("sword").server(Map.of()).build();

        assertThat(new AttackAction(gameplay).handleItemAction(session, sword, "attack", target(1)))
                .isFalse();
    }

    private boolean attack() {
        return new AttackAction(gameplay).handlePlayerAction(session, "fox", "attack", "key1", null, null);
    }

    private VitalDeltaBroadcastMessage published() {
        var attack = ArgumentCaptor.forClass(VitalDeltaBroadcastMessage.class);
        verify(gameplay.getVitalDeltaPublisher(), atLeastOnce()).publishAttack(attack.capture());
        return attack.getValue();
    }

    private WItem flask() {
        WItem flask = WItem.builder()
                .name("flask")
                .server(Map.of("action", "attack", "effects", "physical.damage:1", "dot", "2:1:10:1"))
                .build();
        AdventureData data = new AdventureData();
        data.initDefaults();
        data.setCachedItems(Map.of("flask", flask));
        when(session.getGameplayData()).thenReturn(data);
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn("flask");
        return flask;
    }

    private void sword(double condition) {
        weapon(Map.of("action", "attack", "effects", "physical.damage:12,physical.accuracy:0.1"), condition);
    }

    private void weapon(Map<String, String> server, double condition) {
        WItem sword = WItem.builder()
                .name(SWORD)
                .condition(condition)
                .publicData(
                        Item.builder().parameters(Map.of("wearingSlot", "HAND")).build())
                .server(server)
                .build();
        AdventureData data = new AdventureData();
        data.initDefaults();
        data.setCachedItems(Map.of(SWORD, sword));
        data.setCachedBackpack(PlayerBackpack.builder()
                .wearingItemIds(Map.of(WEARABLE_SLOT.RIGHT_HAND_1, SWORD))
                .build());
        when(session.getGameplayData()).thenReturn(data);
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn(SWORD);
    }

    private WItem areaWeapon(String gameMode) {
        WItem staff = WItem.builder()
                .name("staff")
                .server(Map.of("area_radius", "3", "area_delay", "2"))
                .build();
        AdventureData data = new AdventureData();
        data.setCachedItems(Map.of("staff", staff));
        when(session.getGameplayData()).thenReturn(data);
        when(session.getLastPosition())
                .thenReturn(Vector3.builder().x(0.0).y(64.0).z(0.0).build());
        when(gameplay.resolveGameMode(session)).thenReturn(gameMode);
        return staff;
    }

    private static JsonNode target(int x) {
        return new ObjectMapper().readTree("{\"targetPosition\":{\"x\":" + x + ",\"y\":64,\"z\":0}}");
    }
}
