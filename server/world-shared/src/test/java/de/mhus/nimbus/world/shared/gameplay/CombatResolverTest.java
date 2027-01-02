package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import org.junit.jupiter.api.Test;

class CombatResolverTest {

    private static final VitalDeltaBroadcastMessage ATTACK = VitalDeltaBroadcastMessage.builder()
            .physicalDamage(10)
            .physicalAccuracy(0)
            .critMultiplier(1)
            .build();

    @Test
    void nobodyEvadesASureHit_butTheDefenseCounts() {
        var sure = ATTACK.toBuilder().sureHit(true).build();

        assertThat(CombatResolver.resolve(sure, 4, 1, 0, 1).damage()).isEqualTo(-6);
        assertThat(CombatResolver.resolve(sure, 20, 0, 0, 0)).isEqualTo(new CombatResolver.Result(true, 0));
    }

    @Test
    void otherAttacksNeedAccuracy() {
        assertThat(CombatResolver.resolve(ATTACK, 0, 0, 0, 0)).isEqualTo(new CombatResolver.Result(false, 0));
    }
}
