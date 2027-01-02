package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.shared.utils.FastNoiseLite;
import de.mhus.nimbus.world.generator.flat.water.WaterParameters.Point;
import java.util.ArrayList;
import java.util.List;

/**
 * The line of a river through its points. It only depends on the points and the seed, so it is the same in all hexes it
 * flows through.
 */
class RiverCourse {

    private static final double STEP = 0.5;
    private static final float CURVE_FREQUENCY = 0.018f;
    private static final float WIDTH_FREQUENCY = 0.04f;
    private static final double WIDTH_VARIATION = 0.2;
    /** Curves of short sections are smaller, otherwise the river would turn back. */
    private static final double MAX_CURVE_SHARE = 0.15;

    private static final int SECTION_DISTANCE = 1000;

    /** More than a river can have in one ground or flat, a typing error in a point would take all the memory. */
    private static final int MAX_LENGTH = 10_000;

    /** @param halfWidth distance from the middle to the edge of the water */
    record Sample(double x, double z, double halfWidth) {}

    private final List<Sample> samples = new ArrayList<>();
    private final int[] pointIndexes;

    RiverCourse(List<Point> points, double width, double endWidth, double curves, int seed) {
        requireLength(points);
        FastNoiseLite noise = new FastNoiseLite(seed);
        noise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        pointIndexes = new int[points.size()];
        int sections = points.size() - 1;
        for (int section = 0; section < sections; section++) {
            pointIndexes[section] = samples.size();
            Point from = points.get(section);
            Point to = points.get(section + 1);
            double length = distance(from, to);
            if (length < 1) {
                throw new IllegalArgumentException("Two points of the river are at the same place: " + from);
            }
            double amplitude = Math.min(curves, length * MAX_CURVE_SHARE);
            int steps = (int) Math.ceil(length / STEP);
            for (int step = 0; step < steps; step++) {
                double share = step / (double) steps;
                double[] position = position(points, section, share);
                double[] ahead = position(points, section, share + 1.0 / steps);
                double dx = ahead[0] - position[0];
                double dz = ahead[1] - position[1];
                double distance = Math.max(1e-6, Math.hypot(dx, dz));
                noise.SetFrequency(CURVE_FREQUENCY);
                // The noise reaches about half of its range. Limited softly and without a slope at the points, so
                // that there are no kinks
                double swing = Math.tanh(2 * noise.GetNoise((float) (share * length), section * SECTION_DISTANCE));
                double offset = swing * amplitude * Math.pow(Math.sin(Math.PI * share), 2);
                noise.SetFrequency(WIDTH_FREQUENCY);
                double variation = 1
                        + WIDTH_VARIATION
                                * noise.GetNoise((float) (share * length), (section + 0.5f) * SECTION_DISTANCE);
                double riverWidth = width + (endWidth - width) * (section + share) / sections;
                samples.add(new Sample(
                        position[0] - dz / distance * offset,
                        position[1] + dx / distance * offset,
                        Math.max(1, riverWidth * variation / 2)));
            }
        }
        Point last = points.getLast();
        pointIndexes[sections] = samples.size();
        samples.add(new Sample(last.x(), last.z(), Math.max(1, endWidth / 2)));
    }

    private static void requireLength(List<Point> points) {
        double length = 0;
        for (int i = 1; i < points.size(); i++) {
            length += distance(points.get(i - 1), points.get(i));
        }
        if (length > MAX_LENGTH) {
            throw new IllegalArgumentException("The river would be " + Math.round(length)
                    + " blocks long, possible are " + MAX_LENGTH + ". Check the points or draw it in several parts");
        }
    }

    private static double distance(Point from, Point to) {
        return Math.hypot((double) to.x() - from.x(), (double) to.z() - from.z());
    }

    List<Sample> samples() {
        return samples;
    }

    /** Sample at a point of the river. */
    int indexOf(int point) {
        return pointIndexes[point];
    }

    /** Curve through all points without a kink (Catmull-Rom). */
    private static double[] position(List<Point> points, int section, double share) {
        Point before = points.get(Math.max(0, section - 1));
        Point from = points.get(section);
        Point to = points.get(section + 1);
        Point after = points.get(Math.min(points.size() - 1, section + 2));
        double[] tangentFrom = tangent(before, from, to);
        double[] tangentTo = tangent(from, to, after);
        double t2 = share * share;
        double t3 = t2 * share;
        double weightFrom = 2 * t3 - 3 * t2 + 1;
        double weightTo = 1 - weightFrom;
        double length = distance(from, to);
        double leaving = (t3 - 2 * t2 + share) * length;
        double arriving = (t3 - t2) * length;
        return new double[] {
            weightFrom * from.x() + weightTo * to.x() + leaving * tangentFrom[0] + arriving * tangentTo[0],
            weightFrom * from.z() + weightTo * to.z() + leaving * tangentFrom[1] + arriving * tangentTo[1]
        };
    }

    /** Direction at a point, short for sharp turns. */
    private static double[] tangent(Point before, Point point, Point after) {
        double[] arriving = direction(before, point);
        double[] leaving = direction(point, after);
        return new double[] {(arriving[0] + leaving[0]) / 2, (arriving[1] + leaving[1]) / 2};
    }

    private static double[] direction(Point from, Point to) {
        double length = Math.hypot(to.x() - from.x(), to.z() - from.z());
        return length == 0 ? new double[2] : new double[] {(to.x() - from.x()) / length, (to.z() - from.z()) / length};
    }
}
