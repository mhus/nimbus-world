package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AttackActionTest {

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final PlayerSession session = mock(PlayerSession.class);

    @BeforeEach
    void setUp() {
        when(session.getWorldId()).thenReturn(WorldId.unchecked("r1:w1::i-a"));
        when(session.getGameplayData()).thenReturn(new AdventureData());
        when(gameplay.isAttackAllowed(session, "fox")).thenReturn(true);
        when(gameplay.getItemWear(any(), anyDouble())).thenReturn(0.01);
    }

    @Test
    void bareFistsDoNotWearOut() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn(AdventureGameplay.FIST_ITEM_ID);

        assertThat(new AttackAction(gameplay).handlePlayerAction(session, "fox", "attack", "key1", null, null))
                .isTrue();

        verify(gameplay, never()).applyConstitutionWear(any(), any(), any(), anyDouble(), any());
    }

    @Test
    void weaponsWearOut() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn("iron_sword");

        assertThat(new AttackAction(gameplay).handlePlayerAction(session, "fox", "attack", "key1", null, null))
                .isTrue();

        verify(gameplay).applyConstitutionWear(eq(session), any(), eq("weapon"), eq(0.01), any());
    }

    @Test
    void areaWeaponHitsWhereItIsAimedAt() {
        WItem staff = areaWeapon("E");

        assertThat(new AttackAction(gameplay).handleItemAction(session, staff, "attack", target(4)))
                .isTrue();

        var attack = ArgumentCaptor.forClass(VitalDeltaBroadcastMessage.class);
        verify(gameplay.getVitalDeltaPublisher()).publishAreaAttack(attack.capture(), eq(false), eq(true));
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

    private WItem areaWeapon(String gameMode) {
        WItem staff =
                WItem.builder().name("staff").server(Map.of("area_radius", "3")).build();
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
