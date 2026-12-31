package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Trunk or branch as a bent, tapered tube of blocks with the shape CYLINDER. */
final class Limb {

    static final double STEP = 0.1;

    private static final double BLOCK_RADIUS = 0.5;

    /** Distance of the bends of a gnarled limb in blocks. */
    private static final double BEND_DISTANCE = 1.1;

    /** How much thicker or thinner a gnarled limb gets at its bends. */
    private static final double KNOTS = 0.6;

    private Limb() {}

    record Node(Vec3 position, double radius) {}

    /**
     * Curve that starts in one direction and turns up or down until its end.
     *
     * @param heading seen from above in radians
     * @param rise    angle above the horizon at the start in radians
     * @param endRise the same at the end
     */
    static List<Vec3> grow(Vec3 start, double heading, double rise, double endRise, double length) {
        int steps = Math.max(2, (int) Math.round(length / STEP));
        List<Vec3> points = new ArrayList<>(steps + 1);
        points.add(start);
        for (int step = 0; step < steps; step++) {
            double elevation = rise + (endRise - rise) * (step + 0.5) / steps;
            points.add(points.getLast().plus(Vec3.direction(heading, elevation).times(length / steps)));
        }
        return points;
    }

    /**
     * Give a limb sudden bends and knots like those of an old or dead tree. Its start stays.
     *
     * @param gnarl  how far the bends are off the way in blocks, 0 changes nothing
     * @param upward true if the bends may also move it up and down
     */
    static List<Node> gnarl(List<Node> nodes, double gnarl, boolean upward, Random random) {
        if (gnarl <= 0) {
            return nodes;
        }
        int distance = (int) Math.round(BEND_DISTANCE / STEP);
        int bends = nodes.size() / distance + 2;
        Vec3[] moves = new Vec3[bends];
        double[] thickness = new double[bends];
        moves[0] = new Vec3(0, 0, 0);
        thickness[0] = 1;
        for (int bend = 1; bend < bends; bend++) {
            moves[bend] =
                    new Vec3(between(random, 1), upward ? between(random, 1) : 0, between(random, 1)).times(gnarl);
            thickness[bend] = 1 + between(random, Math.min(0.9, gnarl * KNOTS));
        }
        List<Node> result = new ArrayList<>(nodes.size());
        for (int index = 0; index < nodes.size(); index++) {
            int bend = index / distance;
            double share = (double) (index % distance) / distance;
            Vec3 move = moves[bend].times(1 - share).plus(moves[bend + 1].times(share));
            Node node = nodes.get(index);
            result.add(new Node(
                    node.position().plus(move),
                    node.radius() * (thickness[bend] * (1 - share) + thickness[bend + 1] * share)));
        }
        return result;
    }

    private static double between(Random random, double limit) {
        return (random.nextDouble() * 2 - 1) * limit;
    }

    static void paint(ModelBuilderContext context, EditBlockPainter painter, List<Node> nodes) {
        List<Vec3> points = nodes.stream().map(Node::position).toList();
        for (BlockChain.Piece piece : BlockChain.divide(points, context::isFree)) {
            Node bottom = nodes.get(piece.from());
            Node top = nodes.get(piece.to());
            Vec3 low = bottom.position().relativeTo(piece.position());
            Vec3 high = top.position().relativeTo(piece.position());
            Vec3 lowAxis = axisAt(points, piece.from());
            Vec3 highAxis = axisAt(points, piece.to());
            context.paintShaped(
                    painter,
                    piece.position(),
                    new double[] {
                        top.radius() - BLOCK_RADIUS,
                        0,
                        top.radius() - BLOCK_RADIUS,
                        bottom.radius() - BLOCK_RADIUS,
                        0,
                        bottom.radius() - BLOCK_RADIUS,
                        high.x() - 0.5,
                        high.y() - 1,
                        high.z() - 0.5,
                        low.x() - 0.5,
                        low.y(),
                        low.z() - 0.5,
                        highAxis.x(),
                        highAxis.y(),
                        highAxis.z(),
                        lowAxis.x(),
                        lowAxis.y(),
                        lowAxis.z()
                    },
                    null);
        }
    }

    private static Vec3 axisAt(List<Vec3> points, int index) {
        Vec3 before = points.get(Math.max(0, index - 1));
        Vec3 after = points.get(Math.min(points.size() - 1, index + 1));
        return after.minus(before).normalized();
    }
}
