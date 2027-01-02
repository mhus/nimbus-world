package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WeaponUtilTest {

    @Test
    void areaRadius_isLimitedAndOptional() {
        assertThat(WeaponUtil.getAreaRadius(null)).isZero();
        assertThat(WeaponUtil.getAreaRadius(weapon("x"))).isZero();
        assertThat(WeaponUtil.getAreaRadius(weapon("-1"))).isZero();
        assertThat(WeaponUtil.getAreaRadius(weapon("2.5"))).isEqualTo(2.5);
        assertThat(WeaponUtil.getAreaRadius(weapon("1000"))).isEqualTo(16);
    }

    @Test
    void areaDelay_needsAnArea() {
        assertThat(WeaponUtil.getAreaDelay(null)).isZero();
        assertThat(WeaponUtil.getAreaDelay(weapon("3"))).isZero();
        assertThat(WeaponUtil.getAreaDelay(delayed("3", "2.5"))).isEqualTo(2.5);
        assertThat(WeaponUtil.getAreaDelay(delayed("3", "1000"))).isEqualTo(30);
        assertThat(WeaponUtil.getAreaDelay(delayed("0", "2"))).isZero();
    }

    private static WItem delayed(String radius, String delay) {
        return WItem.builder()
                .server(Map.of("area_radius", radius, "area_delay", delay))
                .build();
    }

    @Test
    void area_hitsTheWholeBody() {
        Vector3 center = at(0, 64, 0);

        assertThat(WeaponUtil.isInArea(center, 2, at(2, 64, 0))).isTrue();
        assertThat(WeaponUtil.isInArea(center, 2, at(2.1, 64, 0))).isFalse();
        // The head reaches into the area, the feet do not
        assertThat(WeaponUtil.isInArea(center, 1, at(0, 62, 0))).isTrue();
        assertThat(WeaponUtil.isInArea(center, 1, at(0, 60, 0))).isFalse();
        assertThat(WeaponUtil.isInArea(center, 1, null)).isFalse();
    }

    @Test
    void reach_isOnlyLimitedForAttacksThatHaveOne() {
        var bow = shot(new WeaponRange(4, 20, 0));

        assertThat(WeaponUtil.isInReach(bow, at(20, 64, 0))).isTrue();
        assertThat(WeaponUtil.isInReach(bow, at(24, 64, 0))).isFalse();
        assertThat(WeaponUtil.isInReach(bow, at(4, 64, 0))).isTrue();
        assertThat(WeaponUtil.isInReach(bow, at(1, 64, 0))).isFalse();
        assertThat(WeaponUtil.isInReach(bow, null)).isTrue();
        assertThat(WeaponUtil.isInReach(VitalDeltaBroadcastMessage.builder().build(), at(600, 64, 0)))
                .isTrue();
    }

    @Test
    void someWeaponsHitLessOftenFarAway() {
        var bow = shot(new WeaponRange(4, 20, 0.5));

        assertThat(WeaponUtil.atTarget(bow, at(4, 64, 0)).getPhysicalAccuracy()).isEqualTo(0.8);
        assertThat(WeaponUtil.atTarget(bow, at(12, 64, 0)).getPhysicalAccuracy())
                .isCloseTo(0.6, within(0.001));
        assertThat(WeaponUtil.atTarget(bow, at(30, 64, 0)).getPhysicalAccuracy())
                .isCloseTo(0.4, within(0.001));
        assertThat(WeaponUtil.atTarget(bow, null)).isSameAs(bow);
    }

    @Test
    void area_hitsHarderInTheCenter() {
        var strike = VitalDeltaBroadcastMessage.builder()
                .center(at(0, 64, 0))
                .radius(2.5)
                .areaFalloff(0.5)
                .damage(DamageType.HEAT, 10.0)
                .physicalAccuracy(0.8)
                .sourcePosition(at(100, 64, 0))
                .build();

        var center = WeaponUtil.atTargetInArea(strike, "cow", at(0.4, 64, 0));
        assertThat(center.damageOf(DamageType.HEAT)).isEqualTo(10);
        assertThat(center.getTargetEntityId()).isEqualTo("cow");
        assertThat(center.getType()).isEqualTo(VitalDeltaBroadcastMessage.TYPE_ATTACK);

        assertThat(WeaponUtil.atTargetInArea(strike, "cow", at(1.5, 64, 0)).damageOf(DamageType.HEAT))
                .isCloseTo(7.5, within(0.001));
        var edge = WeaponUtil.atTargetInArea(strike, "cow", at(0, 64, 2.5));
        assertThat(edge.damageOf(DamageType.HEAT)).isCloseTo(5, within(0.001));
        assertThat(edge.getPhysicalAccuracy()).isEqualTo(0.8);
    }

    @Test
    void areaFalloff_hasADefaultAndReplacesTheOneOfTheRange() {
        assertThat(WeaponUtil.getAreaFalloff(null)).isZero();
        assertThat(WeaponUtil.getAreaFalloff(weapon("0"))).isZero();
        assertThat(WeaponUtil.getAreaFalloff(weapon("3"))).isEqualTo(0.5);

        WItem staff = ranged(Map.of("range", "16", "rangeFalloff", "0.3"));
        staff.setServer(Map.of("area_radius", "3", "area_falloff", "0"));
        assertThat(WeaponUtil.getAreaFalloff(staff)).isZero();
        assertThat(WeaponRange.of(staff)).isEqualTo(new WeaponRange(0, 16, 0));
    }

    @Test
    void range_isReadFromTheItem() {
        assertThat(WeaponRange.of(null)).isEqualTo(WeaponRange.FIST);
        assertThat(WeaponRange.of(ranged(Map.of()))).isEqualTo(new WeaponRange(0, 5, 0));
        assertThat(WeaponRange.of(ranged(Map.of("range", "24", "rangeMin", "4", "rangeFalloff", "0.5"))))
                .isEqualTo(new WeaponRange(4, 24, 0.5));
        assertThat(WeaponRange.of(ranged(Map.of("range", "3", "rangeMin", "9", "rangeFalloff", "7"))))
                .isEqualTo(new WeaponRange(3, 3, 1));
    }

    private static VitalDeltaBroadcastMessage shot(WeaponRange range) {
        return VitalDeltaBroadcastMessage.builder()
                .sourcePosition(at(0, 64, 0))
                .physicalAccuracy(0.8)
                .weaponRange(range)
                .build();
    }

    private static WItem ranged(Map<String, String> parameters) {
        return WItem.builder()
                .name("bow")
                .publicData(Item.builder().parameters(parameters).build())
                .build();
    }

    private static WItem weapon(String radius) {
        return WItem.builder().server(Map.of("area_radius", radius)).build();
    }

    private static Vector3 at(double x, double y, double z) {
        return Vector3.builder().x(x).y(y).z(z).build();
    }
}
