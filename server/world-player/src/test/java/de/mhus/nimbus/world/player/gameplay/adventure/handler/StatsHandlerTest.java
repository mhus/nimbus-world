package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StatsHandlerTest {

    private final StatsHandler stats = new StatsHandler(mock(AdventureGameplay.class));
    private final AdventureData data = new AdventureData();

    @BeforeEach
    void setUp() {
        data.initDefaults();
        data.setCachedSkills(Map.of());
    }

    @Test
    void everyPieceProtectsWithItsOwnValue() {
        wear(armor("leather~a", 1.0, 1.0), armor("leather~b", 2.0, 1.0));

        assertThat(data.getPassiveStats().getStat("physical.defense")).isCloseTo(3.0, within(0.001));
    }

    @Test
    void wornOutArmorProtectsLessAndBrokenArmorNotAtAll() {
        wear(armor("leather~a", 2.0, 0.5), armor("leather~b", 2.0, 0.0));

        assertThat(data.getPassiveStats().getStat("physical.defense")).isCloseTo(1.5, within(0.001));
    }

    @Test
    void onlyTheShieldInTheActiveHandsProtects() {
        WItem first = armor("shield~a", 1.0, 1.0);
        WItem second = armor("shield~b", 2.0, 1.0);
        data.setCachedItems(Map.of(first.getName(), first, second.getName(), second));
        data.setCachedBackpack(PlayerBackpack.builder()
                .activeHandPair(2)
                .wearingItemIds(
                        Map.of(WEARABLE_SLOT.LEFT_HAND_1, first.getName(), WEARABLE_SLOT.LEFT_HAND_2, second.getName()))
                .build());

        stats.recalculatePassiveStats(data);

        assertThat(data.getPassiveStats().getStat("physical.defense")).isCloseTo(2.0, within(0.001));
    }

    @Test
    void combatSkillsAreNotPartOfTheStats() {
        data.setCachedSkills(
                Map.of("combat_melee", 200, "combat_ranged", 200, "combat_magic", 200, "combat_defense", 200));
        wear(armor("leather~a", 1.0, 1.0), armor("leather~b", 1.0, 1.0));

        assertThat(data.getPassiveStats().getStat("physical.defense")).isCloseTo(2.0, within(0.001));
        assertThat(data.getPassiveStats().getStat("physical.defensePercent")).isZero();
        assertThat(data.getPassiveStats().getStat("physical.damagePercent")).isZero();
        assertThat(data.getPassiveStats().getStat("magical.damagePercent")).isZero();
    }

    private void wear(WItem head, WItem body) {
        data.setCachedItems(Map.of(head.getName(), head, body.getName(), body));
        data.setCachedBackpack(PlayerBackpack.builder()
                .wearingItemIds(Map.of(WEARABLE_SLOT.HEAD, head.getName(), WEARABLE_SLOT.BODY, body.getName()))
                .build());
        stats.recalculatePassiveStats(data);
    }

    private static WItem armor(String itemId, double defense, double condition) {
        return WItem.builder()
                .name(itemId)
                .condition(condition)
                .server(Map.of("effects", "physical.defense:" + defense))
                .build();
    }
}
