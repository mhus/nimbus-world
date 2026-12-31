package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.water.RiverCourse.Sample;
import de.mhus.nimbus.world.generator.flat.water.WaterParameters.Point;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Digs a river through places of the world. Its water never flows uphill. */
@Component
public class RiverManipulator implements WaterOperation {

    private static final String POINTS = "points";
    private static final String WIDTH = "width";
    private static final String END_WIDTH = "endWidth";
    private static final String DEPTH = "depth";
    private static final String CURVES = "curves";
    private static final String BANK_WIDTH = "bankWidth";
    private static final String BED = "bed";
    private static final String BANK = "bank";
    private static final String MAX_CUT = "maxCut";
    private static final String MAX_DAM = "maxDam";

    private static final int DEFAULT_WIDTH = 5;
    private static final int DEFAULT_DEPTH = 3;
    private static final int DEFAULT_CURVES = 12;
    private static final int DEFAULT_BANK_WIDTH = 5;
    private static final int DEFAULT_MAX_CUT = 12;
    private static final int DEFAULT_MAX_DAM = 4;
    private static final int MAX_WIDTH = 60;
    private static final int MAX_CURVES = 60;
    /** Banks that decide about the height of the water. */
    private static final int MEASURED_BANK = 3;

    private static final String DEFAULT_BED = "n:sa";

    @Override
    public String getName() {
        return "river";
    }

    @Override
    public String getDescription() {
        return "Dig a river from its source to its mouth. The water follows the ground downhill in small steps, never uphill, and joins lakes and the sea at their height. For a river through several hexes run it in each of them with the points and the seed of the first result: these contain the heights of the water. Paths are not crossed, they stay like a dam.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(
                        POINTS,
                        "Places in the world from the source to the mouth, \"x;z\" or \"x;z;height of the water\", separated by blanks. They may be outside of the hex. Put one on each border between two hexes"),
                FlatParameter.of(WIDTH, "Width of the water, 2 to 60", DEFAULT_WIDTH),
                FlatParameter.of(END_WIDTH, "Width at the mouth, default: width"),
                FlatParameter.of(DEPTH, "Depth in the middle, 1 to 20", DEFAULT_DEPTH),
                FlatParameter.of(CURVES, "How far it swings to the sides between the points, 0 to 60", DEFAULT_CURVES),
                FlatParameter.of(
                        BANK_WIDTH,
                        "Blocks beside the water that lead up or down to the ground, 1 to 40",
                        DEFAULT_BANK_WIDTH),
                FlatParameter.of(BED, "Block below the water", DEFAULT_BED),
                FlatParameter.of(BANK, "Block beside the water, default: the surface stays"),
                FlatParameter.of(MAX_CUT, "Fails if the ground is more than this above the water", DEFAULT_MAX_CUT),
                FlatParameter.of(
                        MAX_DAM, "Fails if the ground beside is more than this below the water", DEFAULT_MAX_DAM),
                FlatParameter.seed());
    }

    /** Adds the heights of the water to the points, so that the river can be continued in the next hex. */
    @Override
    public Map<String, String> complete(WFlat flat, Map<String, String> parameters) {
        River river = readRiver(flat, new WaterParameters(parameters));
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < river.points().size(); i++) {
            Point point = river.points().get(i);
            int sample = river.course().indexOf(i);
            points.add(new Point(
                    point.x(), point.z(), river.surfaces()[sample] == null ? point.level() : river.surfaces()[sample]));
        }
        Map<String, String> complete = new HashMap<>(parameters);
        complete.put(POINTS, points.stream().map(Point::toString).collect(Collectors.joining(" ")));
        return complete;
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        WaterParameters values = new WaterParameters(parameters);
        River river = readRiver(flat, values);
        int depth = values.integer(DEPTH, DEFAULT_DEPTH, 1, 20);
        int bankWidth = values.integer(BANK_WIDTH, DEFAULT_BANK_WIDTH, 1, 40);
        WaterBed bed = new WaterBed(
                flat,
                river.water(),
                new WaterBed.Limits(
                        bankWidth,
                        values.integer(MAX_CUT, DEFAULT_MAX_CUT, 0, 200),
                        values.integer(MAX_DAM, DEFAULT_MAX_DAM, 0, 200)));
        List<Sample> samples = river.course().samples();
        for (int i = 0; i < samples.size(); i++) {
            if (river.surfaces()[i] != null) {
                addSample(flat, bed, samples.get(i), river.surfaces()[i], depth, bankWidth);
            }
        }
        bed.apply(values.material(flat, BED, DEFAULT_BED), values.material(flat, BANK, null));
    }

    private static void addSample(WFlat flat, WaterBed bed, Sample sample, int surface, int depth, int bankWidth) {
        double centerX = sample.x() - flat.getMountX();
        double centerZ = sample.z() - flat.getMountZ();
        double reach = sample.halfWidth() + Math.max(WaterBed.TOUCHING, bankWidth);
        for (int z = (int) Math.ceil(centerZ - reach); z <= centerZ + reach; z++) {
            for (int x = (int) Math.ceil(centerX - reach); x <= centerX + reach; x++) {
                double distance = Math.hypot(x - centerX, z - centerZ);
                double toEdge = distance - sample.halfWidth();
                if (toEdge < 0) {
                    double middle = 1 - Math.pow(distance / sample.halfWidth(), 2);
                    bed.addWater(x, z, distance, surface, Math.max(1, (int) Math.round(depth * middle)));
                } else {
                    bed.addBank(x, z, toEdge, surface);
                }
            }
        }
    }

    /**
     * @param surfaces height of the water at each sample of the course, null where nothing is known about the ground
     */
    private record River(List<Point> points, RiverCourse course, FlatWater water, Integer[] surfaces) {}

    private static River readRiver(WFlat flat, WaterParameters values) {
        List<Point> points = values.points(POINTS);
        requireSource(points);
        requireDownhill(flat, points);
        RiverCourse course = readCourse(points, values);
        FlatWater water = new FlatWater(flat);
        return new River(points, course, water, findSurfaces(flat, water, points, course));
    }

    private static RiverCourse readCourse(List<Point> points, WaterParameters values) {
        double width = values.number(WIDTH, DEFAULT_WIDTH, 2, MAX_WIDTH);
        return new RiverCourse(
                points,
                width,
                values.number(END_WIDTH, width, 2, MAX_WIDTH),
                values.number(CURVES, DEFAULT_CURVES, 0, MAX_CURVES),
                values.seed());
    }

    @Override
    public Area findArea(Map<String, String> parameters) {
        WaterParameters values = new WaterParameters(parameters);
        List<Point> points = values.points(POINTS);
        requireSource(points);
        int around = values.integer(BANK_WIDTH, DEFAULT_BANK_WIDTH, 1, 40) + 2 * MEASURED_BANK;
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (Sample sample : readCourse(points, values).samples()) {
            double reach = sample.halfWidth() + around;
            minX = Math.min(minX, sample.x() - reach);
            minZ = Math.min(minZ, sample.z() - reach);
            maxX = Math.max(maxX, sample.x() + reach);
            maxZ = Math.max(maxZ, sample.z() + reach);
        }
        int x = (int) Math.floor(minX);
        int z = (int) Math.floor(minZ);
        return new Area(x, z, (int) Math.ceil(maxX) - x + 1, (int) Math.ceil(maxZ) - z + 1);
    }

    private static void requireSource(List<Point> points) {
        if (points.size() < 2) {
            throw new IllegalArgumentException("A river needs at least two points");
        }
    }

    private static void requireDownhill(WFlat flat, List<Point> points) {
        Point above = null;
        for (Point point : points) {
            if (point.level() == null) {
                continue;
            }
            if (point.level() < flat.getSeaLevel() || point.level() > 255) {
                throw new IllegalArgumentException(
                        "The water has to be between the sea at " + flat.getSeaLevel() + " and 255: " + point);
            }
            if (above != null && point.level() > above.level()) {
                throw new IllegalArgumentException("The river would flow uphill from " + above + " to " + point);
            }
            above = point;
        }
    }

    /** The water goes down with the ground, but not below the height of the next point that has one. */
    private static Integer[] findSurfaces(WFlat flat, FlatWater water, List<Point> points, RiverCourse course) {
        List<Sample> samples = course.samples();
        Integer[] surfaces = new Integer[samples.size()];
        Integer current = null;
        for (int point = 0; point < points.size(); point++) {
            Integer given = points.get(point).level();
            int from = course.indexOf(point);
            int to = point + 1 < points.size() ? course.indexOf(point + 1) : samples.size();
            Integer next = nextLevel(points, point + 1);
            for (int i = from; i < to; i++) {
                Integer fitting = WaterBed.surfaceFor(flat, findBanks(flat, water, samples, i));
                if (i == from && given != null) {
                    current = given;
                } else {
                    if (fitting != null) {
                        current = current == null ? fitting : Math.min(current, fitting);
                    }
                    if (current != null && next != null) {
                        current = Math.max(current, next);
                    }
                }
                // Without ground it may already be lower when the river gets there
                surfaces[i] = fitting != null ? current : null;
            }
        }
        return surfaces;
    }

    private static Integer nextLevel(List<Point> points, int from) {
        return points.subList(from, points.size()).stream()
                .map(Point::level)
                .filter(level -> level != null)
                .findFirst()
                .orElse(null);
    }

    /** Only across the river: the ground ahead may be much lower, e.g. at a cliff. */
    private static List<Integer> findBanks(WFlat flat, FlatWater water, List<Sample> samples, int index) {
        Sample sample = samples.get(index);
        Sample before = samples.get(Math.max(0, index - 1));
        Sample after = samples.get(Math.min(samples.size() - 1, index + 1));
        double length = Math.max(1e-6, Math.hypot(after.x() - before.x(), after.z() - before.z()));
        double directionX = (after.x() - before.x()) / length;
        double directionZ = (after.z() - before.z()) / length;
        double centerX = sample.x() - flat.getMountX();
        double centerZ = sample.z() - flat.getMountZ();
        double reach = sample.halfWidth() + MEASURED_BANK;
        List<Integer> banks = new ArrayList<>();
        for (int z = (int) Math.ceil(centerZ - reach); z <= centerZ + reach; z++) {
            for (int x = (int) Math.ceil(centerX - reach); x <= centerX + reach; x++) {
                double along = (x - centerX) * directionX + (z - centerZ) * directionZ;
                if (Math.abs(along) <= 1 && Math.hypot(x - centerX, z - centerZ) <= reach) {
                    Integer bank = WaterBed.bankLevel(flat, water, x, z);
                    if (bank != null) {
                        banks.add(bank);
                    }
                }
            }
        }
        return banks;
    }
}
