package de.mhus.nimbus.world.generator.blocks.painter;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.blocks.ManipulatorContext;
import de.mhus.nimbus.world.generator.blocks.generator.EditCachePainter;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Smooth Block Painter.
 * Creates surfaces that are slightly uneven but closed, by moving the corners of the blocks.
 * Only applies offsets to CUBE shape blocks (shape index 1).
 *
 * Parameters:
 * - smoothness: double (default 0.05) - how much to smooth the surface (0.0 = no smoothing, higher = more smoothing)
 *
 * Example:
 * <pre>
 * {
 *   "plateau": {
 *     "position": {"x": 0, "y": 64, "z": 0},
 *     "width": 10,
 *     "depth": 10,
 *     "blockType": "n:s",
 *     "painter": "smooth",
 *     "smoothness": 0.05
 *   }
 * }
 * </pre>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SmoothBlockPainterProvider implements BlockPainterProvider {

    private static final double MAX_SHIFT = 0.2;

    private final CubeCornerShifter cornerShifter;

    @Override
    public String getName() {
        return "smooth";
    }

    @Override
    public String getTitle() {
        return "Smooth Painter";
    }

    @Override
    public EditCachePainter.BlockPainter createPainter(ManipulatorContext context) {
        // Read parameters with defaults
        Double smoothnessParam = context.getDoubleParameter("smoothness");
        final double smoothness = smoothnessParam != null ? smoothnessParam : 0.05;

        log.debug("Creating Smooth Painter: smoothness={}", smoothness);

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

                if (smoothness > 0.0) {
                    corners.shift(
                            painter.getWorld().getWorldId(),
                            block,
                            random -> Math.clamp(random.nextGaussian() * smoothness, -MAX_SHIFT, MAX_SHIFT));
                }

                painter.writeBlock(block, painter.getGroupId());
            }
        };
    }
}
