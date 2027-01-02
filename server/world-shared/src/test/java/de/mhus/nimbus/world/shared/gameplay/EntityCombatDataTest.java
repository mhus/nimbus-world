package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EntityCombatDataTest {

    private final EntityCombatData data = new EntityCombatData();
    private final BaseEffectProcessor processor = new BaseEffectProcessor();

    @BeforeEach
    void setUp() {
        data.initBaseDefaults();
        data.getVital("health").setBaseRegenRate(0);
    }

    @Test
    void anEffectWithTheSameKeyIsReplacedAndCountsAtOnce() {
        data.renewEffects("shield", ActiveEffect.parseAll("physical.defense:50:10", "item:a"));
        assertThat(defense()).isEqualTo(50);
        tick(4);
        assertThat(defense()).isEqualTo(50);

        data.renewEffects("shield", ActiveEffect.parseAll("physical.defense:70:10", "item:b"));

        assertThat(defense()).isEqualTo(70);
        assertThat(data.getActiveEffects()).singleElement().satisfies(effect -> {
            assertThat(effect.getSource()).isEqualTo("item:b");
            assertThat(effect.getDuration()).isEqualTo(10);
        });
    }

    @Test
    void effectsWithOtherKeysAddUpAndEnd() {
        data.renewEffects("shield", ActiveEffect.parseAll("physical.defense:5:10", "item:a"));
        data.renewEffects(
                "stoneskin", ActiveEffect.parseAll("physical.defense:2:20,physical.defensePercent:1:20", "x"));
        assertThat(defense()).isEqualTo(14);

        tick(10);
        tick(1);
        assertThat(defense()).isEqualTo(4);

        data.renewEffects("stoneskin", List.of());
        assertThat(defense()).isZero();
    }

    @Test
    void resistanceReducesDamageOverTimeOfItsType() {
        data.addDot("10:1:10:1:poison", "flask");
        data.renewEffects("antidote", ActiveEffect.parseAll("resistance.poison:0.5:60", "x"));
        tick(1);
        assertThat(data.getVital("health").getCurrent()).isEqualTo(95);

        data.addDot("10:1:10:1:fire", "torch");
        tick(1);
        assertThat(data.getVital("health").getCurrent()).isEqualTo(80);
    }

    @Test
    void anImmuneEntityIsNotPoisoned() {
        EntityCombatData snake =
                EntityCombatData.fromEntityProperties(Map.of("vital_health", "20", "combat_resistance_poison", "1"));

        assertThat(snake.addDot("10:1:10:1:poison", "flask")).isNull();
        assertThat(snake.addDot("10:1:10:1:fire", "torch")).isNotNull();
    }

    @Test
    void wornItemsGiveResistanceToo() {
        PassiveStats stats = new PassiveStats();
        stats.addEffect("resistance.poison", 0.3);
        stats.addEffect("resistance.poison", 0.9);
        data.setPassiveStats(stats);
        assertThat(data.getResistance("poison")).isEqualTo(1);

        stats.reset();
        assertThat(data.getResistance("poison")).isZero();
    }

    private double defense() {
        return data.getCombatStat("physical.defense").getEffective();
    }

    private void tick(double seconds) {
        processor.processTick(data, seconds, null, "w", "e");
    }
}
