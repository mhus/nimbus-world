package de.mhus.nimbus.world.generator.blocks.painter;

import de.mhus.nimbus.generated.types.*;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.blocks.ManipulatorContext;
import de.mhus.nimbus.world.generator.blocks.generator.EditCachePainter;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Rough block painter provider - adds random offset and rotation variance to blocks.
 *
 * Creates rough, irregular surfaces by randomly varying block offsets and rotations.
 * Offsets are only applied to CUBE shape blocks (shape index 1).
 *
 * Parameters:
 * - rotationVarianceX: int (default 0) - Max rotation variance in degrees for X axis
 *   Example: 3 means random value from -1 to +3 degrees
 * - rotationVarianceY: int (default 0) - Max rotation variance in degrees for Y axis
 * - offsetVarianceMin: float (default 0.0) - Min offset variance (applies to all axes x,y,z)
 * - offsetVarianceMax: float (default 0.0) - Max offset variance (applies to all axes x,y,z)
 *
 * Example (rough stone surface):
 * <pre>
 * {
 *   "plateau": {
 *     "position": {"x": 0, "y": 64, "z": 0},
 *     "width": 10,
 *     "depth": 10,
 *     "blockType": "n:s",
 *     "painter": "rough",
 *     "rotationVarianceX": 3,
 *     "rotationVarianceY": 3,
 *     "offsetVarianceMin": -0.1,
 *     "offsetVarianceMax": 0.1
 *   }
 * }
 * </pre>
 *
 * Example (smooth surface - remove variance):
 * <pre>
 * {
 *   "cube": {
 *     "position": {"x": 0, "y": 64, "z": 0},
 *     "width": 10,
 *     "height": 10,
 *     "depth": 10,
 *     "blockType": "n:s",
 *     "painter": "rough",
 *     "rotationVarianceX": 0,
 *     "rotationVarianceY": 0,
 *     "offsetVarianceMin": 0.0,
 *     "offsetVarianceMax": 0.0
 *   }
 * }
 * </pre>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RoughBlockPainterProvider implements BlockPainterProvider {

    private final CubeCornerShifter cornerShifter;

    @Override
    public String getName() {
        return "rough";
    }

    @Override
    public String getTitle() {
        return "Rough Painter";
    }

    @Override
    public EditCachePainter.BlockPainter createPainter(ManipulatorContext context) {
        // Read parameters
        Integer rotationVarianceX = context.getIntParameter("rotationVarianceX");
        if (rotationVarianceX == null) rotationVarianceX = 0;

        Integer rotationVarianceY = context.getIntParameter("rotationVarianceY");
        if (rotationVarianceY == null) rotationVarianceY = 0;

        Double offsetVarianceMin = context.getDoubleParameter("offsetVarianceMin");
        if (offsetVarianceMin == null) offsetVarianceMin = 0.0;

        Double offsetVarianceMax = context.getDoubleParameter("offsetVarianceMax");
        if (offsetVarianceMax == null) offsetVarianceMax = 0.0;

        final int finalRotationVarianceX = rotationVarianceX;
        final int finalRotationVarianceY = rotationVarianceY;
        final double finalOffsetVarianceMin = offsetVarianceMin;
        final double finalOffsetVarianceMax = offsetVarianceMax;

        final Random random = new Random();

        log.debug(
                "Creating rough painter: rotX={}, rotY={}, offsetMin={}, offsetMax={}",
                finalRotationVarianceX,
                finalRotationVarianceY,
                finalOffsetVarianceMin,
                finalOffsetVarianceMax);

        // Create painter with rough logic
        CubeCornerShifter.Drawing corners = cornerShifter.newDrawing();
        return new EditCachePainter.BlockPainter() {
            @Override
            public void paint(EditCachePainter painter, int x, int y, int z) {
                // Create block
                Block block = Block.builder()
                        .position(de.mhus.nimbus.generated.types.Vector3Int.builder()
                                .x(x)
                                .y(y)
                                .z(z)
                                .build())
                        .build();

                // Fill block with BlockDef (sets blockTypeId)
                BlockDef blockDef = painter.getBlockDef();
                blockDef.fillBlock(block);

                // Apply rotation variance if configured
                if (finalRotationVarianceX != 0 || finalRotationVarianceY != 0) {
                    double rotX = randomVariance(random, finalRotationVarianceX);
                    double rotY = randomVariance(random, finalRotationVarianceY);

                    RotationXY rotation = RotationXY.builder().x(rotX).y(rotY).build();
                    block.setRotation(rotation);
                }

                if (finalOffsetVarianceMin != 0.0 || finalOffsetVarianceMax != 0.0) {
                    corners.shift(
                            painter.getWorld().getWorldId(),
                            block,
                            corner -> randomRange(corner, finalOffsetVarianceMin, finalOffsetVarianceMax));
                }

                painter.writeBlock(block, painter.getGroupId());
            }

            /**
             * Generate random variance value from -1 to +maxVariance
             */
            private double randomVariance(Random random, int maxVariance) {
                if (maxVariance == 0) return 0.0;
                // Generate value from -1 to +maxVariance
                return -1.0 + random.nextDouble() * (maxVariance + 1.0);
            }

            /**
             * Generate random value in range [min, max]
             */
            private double randomRange(Random random, double min, double max) {
                if (min == max) return min;
                return min + random.nextDouble() * (max - min);
            }
        };
    }
}
