package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ItemValuesTest {

    private static final Map<String, String> ATTACK = Map.of("action", "attack", "effects", "magical.damage:10");

    @Test
    void aSwordGetsWeakerButAScrollDoesNot() {
        WItem sword = item("weapon", Map.of("wearingSlot", "HAND"), 0.2);
        WItem scroll = item("scroll", Map.of(), 0.2);

        assertThat(ItemValues.effects(sword)).containsEntry("magical.damage", 6.0);
        assertThat(ItemValues.effects(scroll)).containsEntry("magical.damage", 10.0);
        assertThat(ItemValues.effects(item("scroll", Map.of(), 0))).isEmpty();
    }

    @Test
    void aScrollIsNotRepairedLikeAWeapon() {
        assertThat(ItemValues.category(item("wand", Map.of("wearingSlot", "HAND"), 1)))
                .isEqualTo("weapon");
        assertThat(ItemValues.category(item("scroll", Map.of(), 1))).isEqualTo("scroll");
    }

    @Test
    void anEffectWithADurationBelongsToTheUseAndNotToWearing() {
        WItem shield = WItem.builder()
                .name("shield~a")
                .condition(0.5)
                .server(Map.of("action", "effect", "effects", "physical.defense:4:10,physical.evasion:0.1,nonsense"))
                .publicData(
                        Item.builder().parameters(Map.of("wearingSlot", "HAND")).build())
                .build();

        assertThat(ItemValues.effects(shield)).containsOnlyKeys("physical.evasion");
        assertThat(ItemValues.useEffects(shield)).singleElement().satisfies(effect -> {
            assertThat(effect.getStat()).isEqualTo("physical.defense");
            assertThat(effect.getValue()).isEqualTo(3);
            assertThat(ItemValues.itemIdOf(effect)).isEqualTo("shield~a");
        });
        assertThat(ItemValues.isUsedUp(shield)).isFalse();

        shield.setCondition(0.0);
        assertThat(ItemValues.useEffects(shield)).isEmpty();
    }

    @Test
    void anItemProtectsAgainstWhatItHasValuesFor() {
        assertThat(ItemValues.protectedTypes(protecting(Map.of()))).containsExactly(DamageType.PHYSICAL);
        assertThat(ItemValues.protectedTypes(protecting(Map.of("effects", "heat.defense:3:10,cold.defense:1"))))
                .containsExactly(DamageType.HEAT, DamageType.COLD);
        assertThat(ItemValues.protectedTypes(
                        protecting(Map.of("damageType", "physical,magical", "effects", "lightning.defense:1"))))
                .containsExactly(DamageType.PHYSICAL, DamageType.MAGICAL, DamageType.LIGHTNING);
    }

    private static WItem protecting(Map<String, String> server) {
        return WItem.builder().name("cloak").server(server).build();
    }

    private static WItem item(String type, Map<String, String> parameters, double condition) {
        return WItem.builder()
                .name("item~a")
                .condition(condition)
                .server(ATTACK)
                .publicData(Item.builder().type(type).parameters(parameters).build())
                .build();
    }
}
