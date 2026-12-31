package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.water.WaterParameters.Point;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Digs a single lake at a place of the world, unlike the random ones of {@code lakes}. */
@Component
public class LakeManipulator implements WaterOperation {

    private static final String CENTER = "center";
    private static final String SIZE_X = "sizeX";
    private static final String SIZE_Z = "sizeZ";
    private static final String DEPTH = "depth";
    private static final String LEVEL = "level";
    private static final String IRREGULAR = "irregular";
    private static final String BANK_WIDTH = "bankWidth";
    private static final String BED = "bed";
    private static final String BANK = "bank";
    private static final String MAX_CUT = "maxCut";
    private static final String MAX_DAM = "maxDam";

    private static final int DEFAULT_SIZE = 40;
    private static final int DEFAULT_DEPTH = 5;
    private static final double DEFAULT_IRREGULAR = 0.4;
    private static final int DEFAULT_BANK_WIDTH = 6;
    private static final int DEFAULT_MAX_CUT = 12;
    private static final int DEFAULT_MAX_DAM = 4;
    private static final int MEASURED_BANK = 3;
    /** Share of the way to the middle after which the lake has its full depth. */
    private static final double SLOPE = 0.6;

    private static final String DEFAULT_BED = "n:sa";

    @Override
    public String getName() {
        return "lake";
    }

    @Override
    public String getDescription() {
        return "Dig one lake at a place of the world. The water stands just below the lowest shore, small gaps in the shore are filled. For a lake on the border of two hexes run it in both with the parameters of the first result.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(CENTER, "Middle of the lake in the world, \"x;z\""),
                FlatParameter.of(SIZE_X, "Size from west to east, 5 to 300", DEFAULT_SIZE),
                FlatParameter.of(SIZE_Z, "Size from south to north, default: sizeX"),
                FlatParameter.of(DEPTH, "Depth in the middle, 1 to 40", DEFAULT_DEPTH),
                FlatParameter.of(LEVEL, "Height of the water, default: fits to the ground around it"),
                FlatParameter.of(
                        IRREGULAR, "Shape of the shore, 0 for an ellipse to 1 for deep bays", DEFAULT_IRREGULAR),
                FlatParameter.of(
                        BANK_WIDTH,
                        "Blocks beside the water that lead up or down to the ground, 1 to 40",
                        DEFAULT_BANK_WIDTH),
                FlatParameter.of(BED, "Block below the water", DEFAULT_BED),
                FlatParameter.of(BANK, "Block beside the water, default: the surface stays"),
                FlatParameter.of(MAX_CUT, "Fails if the ground is more than this above the water", DEFAULT_MAX_CUT),
                FlatParameter.of(MAX_DAM, "Fails if the shore is more than this below the water", DEFAULT_MAX_DAM),
                FlatParameter.seed());
    }

    /** Adds the height of the water, so that the lake can be continued in the next hex. */
    @Override
    public Map<String, String> complete(WFlat flat, Map<String, String> parameters) {
        Map<String, String> complete = new HashMap<>(parameters);
        complete.put(LEVEL, String.valueOf(findLevel(flat, new FlatWater(flat), new WaterParameters(parameters))));
        return complete;
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        WaterParameters values = new WaterParameters(parameters);
        FlatWater water = new FlatWater(flat);
        WaterOutline outline = outline(values);
        int surface = findLevel(flat, water, values);
        int depth = values.integer(DEPTH, DEFAULT_DEPTH, 1, 40);
        double slope = Math.min(width(values), length(values)) / 2 * SLOPE;
        WaterBed bed = new WaterBed(
                flat,
                water,
                new WaterBed.Limits(
                        values.integer(BANK_WIDTH, DEFAULT_BANK_WIDTH, 1, 40),
                        values.integer(MAX_CUT, DEFAULT_MAX_CUT, 0, 200),
                        values.integer(MAX_DAM, DEFAULT_MAX_DAM, 0, 200)));
        for (int localZ = 0; localZ < flat.getSizeZ(); localZ++) {
            for (int localX = 0; localX < flat.getSizeX(); localX++) {
                double distance = outline.distance(flat.getMountX() + localX, flat.getMountZ() + localZ);
                if (distance < 0) {
                    int bottom = (int) Math.round(depth * WaterBed.smooth(-distance / slope));
                    bed.addWater(localX, localZ, distance, surface, Math.max(1, bottom));
                } else {
                    bed.addBank(localX, localZ, distance, surface);
                }
            }
        }
        bed.apply(values.material(flat, BED, DEFAULT_BED), values.material(flat, BANK, null));
    }

    @Override
    public Area findArea(Map<String, String> parameters) {
        WaterParameters values = new WaterParameters(parameters);
        return outline(values).area(values.integer(BANK_WIDTH, DEFAULT_BANK_WIDTH, 1, 40) + 2 * MEASURED_BANK);
    }

    private static int findLevel(WFlat flat, FlatWater water, WaterParameters values) {
        Integer level = values.level(flat, LEVEL);
        if (level != null) {
            return level;
        }
        WaterOutline outline = outline(values);
        List<Integer> shore = new ArrayList<>();
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                double distance = outline.distance(flat.getMountX() + x, flat.getMountZ() + z);
                if (distance >= 0 && distance <= MEASURED_BANK) {
                    Integer bank = WaterBed.bankLevel(flat, water, x, z);
                    if (bank != null) {
                        shore.add(bank);
                    }
                }
            }
        }
        Integer surface = WaterBed.surfaceFor(flat, shore);
        if (surface == null) {
            throw new IllegalArgumentException("The lake is not in this hex, or there is no ground around it");
        }
        return surface;
    }

    private static WaterOutline outline(WaterParameters values) {
        Point center = values.point(CENTER);
        return new WaterOutline(
                center,
                width(values),
                length(values),
                values.number(IRREGULAR, DEFAULT_IRREGULAR, 0, 1),
                values.seed());
    }

    private static double width(WaterParameters values) {
        return values.number(SIZE_X, DEFAULT_SIZE, 5, 300);
    }

    private static double length(WaterParameters values) {
        return values.number(SIZE_Z, width(values), 5, 300);
    }
}
