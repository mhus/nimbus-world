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
    void anEnemyIsResistantByItsProperties() {
        var giant = EntityCombatData.fromEntityProperties(Map.of(
                "combat_cold_defense", "20",
                "combat_cold_damage", "6",
                "combat_physical_damage", "9",
                "combat_attackSpeed", "0.5"));

        assertThat(giant.getEffective("cold.defense")).isEqualTo(20);
        assertThat(giant.getEffective("cold.damage")).isEqualTo(6);
        assertThat(giant.getEffective("heat.defense")).isZero();
        assertThat(giant.getEffective("physical.damage")).isEqualTo(9);
        assertThat(giant.getEffective("attackSpeed")).isEqualTo(0.5);
        assertThat(giant.getEffective("critMultiplier")).isEqualTo(1.5);
        assertThat(CombatDefense.of(giant).against(DamageType.COLD)).isEqualTo(20);
    }

    @Test
    void whatIsWornProtectsAgainstElements() {
        var stats = new PassiveStats();
        stats.addEffect("heat.defense", 4);
        stats.addEffect("heat.defensePercent", 0.5);
        data.setPassiveStats(stats);

        tick(1);

        assertThat(data.getEffective("heat.defense")).isEqualTo(6);
        assertThat(data.getEffective("cold.defense")).isZero();
    }

    @Test
    void resistancesOfAllSourcesAreAddedUp() {
        assertThat(data.getResistances()).isEmpty();

        var stats = new PassiveStats();
        stats.addEffect("resistance.poison", 0.25);
        stats.addEffect("heat.defense", 4);
        data.setPassiveStats(stats);
        data.renewEffects("potion", ActiveEffect.parseAll("resistance.poison:0.5:60,resistance.heat:1:60", "x"));

        assertThat(data.getResistances()).containsOnly(Map.entry("heat", 1.0), Map.entry("poison", 0.75));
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
    void movingAndFightingAreParalyzedOnTheirOwn() {
        data.addHitEffects("paralyze.move:1:4", "web");

        assertThat(data.isParalyzed(Paralysis.MOVE)).isTrue();
        assertThat(data.isParalyzed(Paralysis.FIGHT)).isFalse();

        tick(4);
        assertThat(data.isParalyzed(Paralysis.MOVE)).isFalse();
    }

    @Test
    void nobodyIsParalyzedAllTheTime() {
        assertThat(data.addHitEffects("paralyze.move:1:4", "web")).hasSize(1);
        tick(3);

        assertThat(data.addHitEffects("paralyze.move:1:4", "other")).isEmpty();
        tick(1);
        assertThat(data.isParalyzed(Paralysis.MOVE)).isFalse();
        assertThat(data.addHitEffects("paralyze.move:1:4", "web")).isEmpty();
        assertThat(data.addHitEffects("paralyze.fight:1:4", "web")).hasSize(1);
    }

    @Test
    void resistanceShortensAParalysis() {
        data.renewEffects("potion", ActiveEffect.parseAll("resistance.paralyze:0.5:60", "x"));
        assertThat(data.addHitEffects("paralyze.move:1:4", "web"))
                .singleElement()
                .satisfies(effect -> assertThat(effect.getDuration()).isEqualTo(2));

        EntityCombatData golem = EntityCombatData.fromEntityProperties(Map.of("combat_resistance_paralyze", "1"));
        assertThat(golem.addHitEffects("paralyze.move:1:4", "web")).isEmpty();
    }

    @Test
    void aHitLeavesOtherEffectsAlone() {
        data.renewEffects("shield", ActiveEffect.parseAll("physical.defense:5:10", "x"));
        double raised = defense();

        data.addHitEffects("paralyze.fight:1:4,physical.defense:-2:10,health.current:-50,mana.max:5,x", "curse");
        data.addHitEffects("physical.defense:-2:10:0", "never");
        data.addHitEffects(null, null);

        assertThat(defense()).isEqualTo(raised - 2);
        assertThat(data.getActiveEffects()).hasSize(3);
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
