package de.mhus.nimbus.world.shared.gameplay;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.Vector3;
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
    void area_hitsTheWholeBody() {
        Vector3 center = at(0, 64, 0);

        assertThat(WeaponUtil.isInArea(center, 2, at(2, 64, 0))).isTrue();
        assertThat(WeaponUtil.isInArea(center, 2, at(2.1, 64, 0))).isFalse();
        // The head reaches into the area, the feet do not
        assertThat(WeaponUtil.isInArea(center, 1, at(0, 62, 0))).isTrue();
        assertThat(WeaponUtil.isInArea(center, 1, at(0, 60, 0))).isFalse();
        assertThat(WeaponUtil.isInArea(center, 1, null)).isFalse();
    }

    private static WItem weapon(String radius) {
        return WItem.builder().server(Map.of("area_radius", radius)).build();
    }

    private static Vector3 at(double x, double y, double z) {
        return Vector3.builder().x(x).y(y).z(z).build();
    }
}
