package de.mhus.nimbus.world.generator.flat.water;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

class WaterSlopeTest {

    private static final double LOWERED = 0.12;
    private static final Offset<Double> EXACT = within(0.001);

    /** Water that flows to the east, one height for each x. */
    private static WaterSlope river(int seaLevel, int... surfaces) {
        WFlat flat = WFlat.builder()
                .seaLevel(seaLevel)
                .seaBlockId("n:o")
                .borderProtected(false)
                .build();
        flat.initWithSize(surfaces.length, 3);
        flat.setMaterial(
                1,
                WFlat.MaterialDefinition.builder()
                        .blockDef("n:sa")
                        .hasOcean(true)
                        .build());
        for (int x = 0; x < surfaces.length; x++) {
            for (int z = 0; z < 3; z++) {
                flat.setLevel(x, z, surfaces[x] - 1);
                flat.setColumn(x, z, 1);
                if (surfaces[x] > seaLevel) {
                    flat.setExtraBlock(x, surfaces[x], z, "n:w@s:default");
                }
            }
        }
        return new WaterSlope(flat, new FlatWater(flat));
    }

    private static double west(List<Float> offsets) {
        assertThat(offsets.get(13)).isEqualTo(offsets.get(22));
        return offsets.get(13);
    }

    private static double east(List<Float> offsets) {
        assertThat(offsets.get(16)).isEqualTo(offsets.get(19));
        return offsets.get(16);
    }

    @Test
    void aStepBecomesASlope() {
        WaterSlope slope = river(50, 70, 70, 69, 69);

        List<Float> above = slope.findOffsets(1, 70, 1).orElseThrow();
        List<Float> below = slope.findOffsets(2, 69, 1).orElseThrow();

        assertThat(west(above)).isEqualTo(-LOWERED, EXACT);
        assertThat(70 + east(above)).isEqualTo(69.5 - LOWERED, EXACT);
        assertThat(69 + west(below)).isEqualTo(69.5 - LOWERED, EXACT);
        assertThat(east(below)).isEqualTo(-LOWERED, EXACT);
        assertThat(slope.findOffsets(1, 69, 1)).isEmpty();
    }

    @Test
    void aWaterfallIsRoundedAndDoesNotRaiseTheWaterBelow() {
        WaterSlope slope = river(50, 80, 80, 60, 60);

        assertThat(east(slope.findOffsets(1, 80, 1).orElseThrow())).isEqualTo(-0.5 - LOWERED, EXACT);
        assertThat(west(slope.findOffsets(2, 60, 1).orElseThrow())).isEqualTo(-LOWERED, EXACT);
    }

    @Test
    void theBedDoesNotStickOutOfTheWater() {
        WaterSlope slope = river(50, 70, 70, 69, 69);
        List<Float> offsets = new ArrayList<>(Collections.nCopies(24, 0f));
        offsets.set(13, 1f);
        offsets.set(16, 1f);
        offsets.set(22, 0.2f);

        slope.keepBedCovered(offsets, 1, 1, 69);

        assertThat(offsets.get(13)).isEqualTo(1 - 0.12f - 0.05f, within(0.001f));
        assertThat(offsets.get(16)).isEqualTo(0.5f - 0.12f - 0.05f, within(0.001f));
        assertThat(offsets.get(22)).isEqualTo(0.2f);
    }

    @Test
    void aRiverGoesDownToTheSea() {
        WaterSlope slope = river(50, 51, 51, 50, 50);

        assertThat(east(slope.findOffsets(1, 51, 1).orElseThrow())).isEqualTo(-1, EXACT);
        assertThat(slope.findOffsets(2, 50, 1)).isEmpty();
    }
}
