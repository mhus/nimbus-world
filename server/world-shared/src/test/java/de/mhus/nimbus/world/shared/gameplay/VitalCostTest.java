package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class VitalCostTest {

    @Test
    void readsWhatIsValid() {
        assertThat(VitalCost.parseAll("adrenaline:100, mana:2.5,stamina,health:x,air:0"))
                .containsExactly(new VitalCost("adrenaline", 100), new VitalCost("mana", 2.5));
        assertThat(VitalCost.parseAll(null)).isEmpty();
    }

    @Test
    void everythingHasToBeThereAndNobodyPaysWithTheLife() {
        EntityCombatData data = new EntityCombatData();
        data.initBaseDefaults();
        List<VitalCost> costs = VitalCost.parseAll("mana:50,health:40");

        assertThat(data.findUnpayable(costs)).isNull();
        data.pay(costs);
        assertThat(data.getVitalCurrent("mana")).isEqualTo(50);
        assertThat(data.getVitalCurrent("health")).isEqualTo(60);

        assertThat(data.findUnpayable(VitalCost.parseAll("mana:50,health:60"))).isEqualTo("health");
        assertThat(data.findUnpayable(VitalCost.parseAll("mana:51"))).isEqualTo("mana");
        assertThat(data.findUnpayable(VitalCost.parseAll("adrenaline:1"))).isEqualTo("adrenaline");
    }
}
