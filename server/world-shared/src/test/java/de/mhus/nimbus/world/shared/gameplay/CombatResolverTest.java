package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class CombatResolverTest {

    private static final CombatDefense NONE = new CombatDefense(Map.of(), 0, 0);

    private static final VitalDeltaBroadcastMessage ATTACK = VitalDeltaBroadcastMessage.builder()
            .damage(DamageType.PHYSICAL, 10.0)
            .physicalAccuracy(0)
            .critMultiplier(1)
            .build();

    private static final VitalDeltaBroadcastMessage FLAMING_SWORD = ATTACK.toBuilder()
            .damage(DamageType.HEAT, 6.0)
            .damage(DamageType.LIGHTNING, 2.0)
            .physicalAccuracy(1)
            .build();

    @Test
    void nobodyEvadesASureHit_butTheDefenseCounts() {
        var sure = ATTACK.toBuilder().sureHit(true).build();

        assertThat(CombatResolver.resolve(sure, new CombatDefense(Map.of(DamageType.PHYSICAL, 4.0), 1, 1))
                        .damage())
                .isEqualTo(-6);
        assertThat(CombatResolver.resolve(sure, new CombatDefense(Map.of(DamageType.PHYSICAL, 20.0), 0, 0)))
                .isEqualTo(new CombatResolver.Result(true, 0));
    }

    @Test
    void otherAttacksNeedAccuracy() {
        assertThat(CombatResolver.resolve(ATTACK, NONE)).isEqualTo(new CombatResolver.Result(false, 0));
    }

    @Test
    void everyDamageIsReducedByItsOwnDefenseBeforeTheyAreAddedUp() {
        assertThat(CombatResolver.resolve(FLAMING_SWORD, NONE).damage()).isEqualTo(-18);

        // what is too much against heat does not help against the rest
        var fireSpirit = new CombatDefense(Map.of(DamageType.HEAT, 100.0, DamageType.PHYSICAL, 1.0), 0, 0);
        assertThat(CombatResolver.resolve(FLAMING_SWORD, fireSpirit).damage()).isEqualTo(-11);
    }

    @Test
    void elementsMissTogetherWithTheAttack() {
        var missed =
                FLAMING_SWORD.toBuilder().physicalAccuracy(0).magicalAccuracy(1).build();

        assertThat(CombatResolver.resolve(missed, NONE)).isEqualTo(new CombatResolver.Result(false, 0));
    }

    @Test
    void anAttackOfElementsOnlyHitsByTheBetterWay() {
        var breath = VitalDeltaBroadcastMessage.builder()
                .damage(DamageType.COLD, 7.0)
                .magicalAccuracy(1)
                .critMultiplier(1)
                .build();

        assertThat(CombatResolver.resolve(breath, NONE).damage()).isEqualTo(-7);
        assertThat(CombatResolver.resolve(breath, new CombatDefense(Map.of(), 0, 1))
                        .hit())
                .isFalse();
    }

    @Test
    void theDamagesAreSentToTheOtherServices() {
        var mapper = new ObjectMapper();

        var received = mapper.readValue(mapper.writeValueAsString(FLAMING_SWORD), VitalDeltaBroadcastMessage.class);

        assertThat(received).isEqualTo(FLAMING_SWORD);
    }
}
