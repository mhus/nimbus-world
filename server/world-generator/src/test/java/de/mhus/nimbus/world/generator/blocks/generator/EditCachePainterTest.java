package de.mhus.nimbus.world.generator.blocks.generator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.shared.layer.WEditCacheService;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EditCachePainterTest {

    private EditCachePainter painter;
    private Set<String> paintedBlocks;

    @BeforeEach
    void setUp() {
        WEditCacheService editService = mock(WEditCacheService.class);
        WWorld world = mock(WWorld.class);
        BlockDef blockDef = mock(BlockDef.class);
        paintedBlocks = new HashSet<>();
        // Custom Painter: markiere alle gesetzten Blöcke
        doAnswer(invocation -> {
                    Object block = invocation.getArgument(3);
                    if (block instanceof Block) paintedBlocks.add(block.toString());
                    return null;
                })
                .when(editService)
                .doSetAndSendBlock(any(), any(), any(), any(Block.class), nullable(String.class));
        painter = new EditCachePainter(editService);
        painter.setContext(world, "layer", "model", null, blockDef);
    }

    @Test
    void testCube() {
        paintedBlocks.clear();
        painter.cube(0, 0, 0, 2, 2, 2);
        assertEquals(8, paintedBlocks.size(), "Cube sollte 8 Blöcke setzen");
    }

    @Test
    void testLine() {
        paintedBlocks.clear();
        painter.line(0, 0, 0, 0, 0, 3);
        assertEquals(4, paintedBlocks.size(), "Line sollte 4 Blöcke setzen");
    }

    @Test
    void testCircleY() {
        paintedBlocks.clear();
        painter.circleY(0, 0, 0, 2);
        assertFalse(paintedBlocks.isEmpty(), "CircleY sollte Blöcke setzen");
    }

    @Test
    void testSphereOutline() {
        paintedBlocks.clear();
        painter.sphereOutline(0, 0, 0, 2);
        assertFalse(paintedBlocks.isEmpty(), "SphereOutline sollte Blöcke setzen");
    }

    @Test
    void testCustomPainterEffect() {
        paintedBlocks.clear();
        painter.setPainter(EditCachePainter.RASTER_PAINTER);
        painter.cube(0, 0, 0, 2, 1, 1);
        assertTrue(paintedBlocks.size() < 2, "Custom Painter sollte weniger Blöcke setzen");
    }

    @Test
    void anArchIsClosedAndSymmetric() {
        for (int width : new int[] {3, 4, 7, 8, 15}) {
            Set<String> blocks = new HashSet<>();
            painter.setPainter(new EditCachePainter.BlockPainter() {
                @Override
                public void paint(EditCachePainter target, int x, int y, int z) {
                    blocks.add(x + "," + y);
                }
            });
            painter.arch(0, 0, 0, width, 3, 1);

            Set<String> reached = new HashSet<>();
            Deque<int[]> open = new ArrayDeque<>(List.of(new int[] {0, 0}));
            while (!open.isEmpty()) {
                int[] at = open.pop();
                if (blocks.contains(at[0] + "," + at[1]) && reached.add(at[0] + "," + at[1])) {
                    open.push(new int[] {at[0] + 1, at[1]});
                    open.push(new int[] {at[0] - 1, at[1]});
                    open.push(new int[] {at[0], at[1] + 1});
                    open.push(new int[] {at[0], at[1] - 1});
                }
            }
            assertEquals(blocks, reached, "no gap at width " + width);
            Set<String> mirrored = new HashSet<>();
            for (String block : blocks) {
                String[] at = block.split(",");
                mirrored.add(width - 1 - Integer.parseInt(at[0]) + "," + at[1]);
            }
            assertEquals(blocks, mirrored, "symmetric at width " + width);
            assertFalse(blocks.contains(width / 2 + ",2"), "open below at width " + width);
        }
    }
}
