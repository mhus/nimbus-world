package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import java.util.List;

/**
 * Long leaf of blocks with the shape FROND.
 *
 * @param width of each half where it is widest
 * @param sag   how far the halves hang down for each block of their width
 */
record Frond(double width, double sag) {

    /** Part of the length where it gets wider. */
    private static final double BASE = 0.2;

    private static final double BASE_WIDTH = 0.3;

    /**
     * @param midrib  from the start to the tip
     * @param heading direction of the midrib seen from above in radians
     */
    void paint(ModelBuilderContext context, List<EditBlockPainter> painters, List<Vec3> midrib, double heading) {
        Vec3 side = Vec3.direction(heading + Math.PI / 2, 0);
        EditBlockPainter painter = context.pick(painters);
        double last = midrib.size() - 1.0;
        List<BlockChain.Piece> pieces = BlockChain.divide(midrib, context::isFree);
        for (BlockChain.Piece piece : pieces) {
            // A single block can not get wider and narrow again
            double startWidth = pieces.size() == 1 ? width : widthAt(piece.from() / last);
            Vec3 start = midrib.get(piece.from()).relativeTo(piece.position());
            Vec3 end = midrib.get(piece.to()).relativeTo(piece.position());
            context.paintShaped(
                    painter,
                    piece.position(),
                    new double[] {
                        start.x(),
                        start.y(),
                        start.z(),
                        end.x(),
                        end.y(),
                        end.z(),
                        startWidth,
                        widthAt(piece.to() / last),
                        sag,
                        side.x(),
                        side.z()
                    },
                    null);
        }
    }

    private double widthAt(double progress) {
        double base = Math.min(1, BASE_WIDTH + (1 - BASE_WIDTH) * progress / BASE);
        return width * base * Math.sqrt(Math.max(0, 1 - progress * progress));
    }
}
