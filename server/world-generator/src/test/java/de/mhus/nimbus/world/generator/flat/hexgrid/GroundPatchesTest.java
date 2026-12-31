package de.mhus.nimbus.world.generator.flat.hexgrid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class GroundPatchesTest {

    private static final int SIZE = 400;

    @Test
    void coversTheShareWithPatchesInsteadOfStripes() {
        for (double ratio : new double[] {0.1, 0.3}) {
            GroundPatches patches = new GroundPatches(1337, ratio);
            int covered = 0;
            for (int x = -SIZE; x < SIZE; x++) {
                int longest = 0;
                int run = 0;
                for (int z = -SIZE; z < SIZE; z++) {
                    run = patches.contains(x, z) ? run + 1 : 0;
                    longest = Math.max(longest, run);
                    covered += run > 0 ? 1 : 0;
                }
                assertThat(longest).isLessThan(SIZE / 4);
            }
            assertThat(covered / (4.0 * SIZE * SIZE)).isCloseTo(ratio, within(ratio * 0.25));
        }
    }

    @Test
    void knowsNoneAndAll() {
        assertThat(new GroundPatches(1, 0).contains(5, 5)).isFalse();
        assertThat(new GroundPatches(1, 1).contains(5, 5)).isTrue();
    }
}
