package de.mhus.nimbus.world.generator.flat.water;

import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

/** Reads the parameters of the operations for water. Invalid values are refused with the reason. */
@RequiredArgsConstructor
class WaterParameters {

    private final Map<String, String> values;

    /**
     * Place in the world.
     *
     * @param level height of the water, null if it is not known
     */
    record Point(int x, int z, Integer level) {

        @Override
        public String toString() {
            return x + ";" + z + (level == null ? "" : ";" + level);
        }
    }

    double number(String name, double defaultValue, double min, double max) {
        String text = values.get(name);
        if (StringUtils.isBlank(text)) {
            return defaultValue;
        }
        double value = NumberUtils.toDouble(text.trim(), Double.NaN);
        if (!(value >= min && value <= max)) {
            throw new IllegalArgumentException(name + " has to be " + format(min) + " to " + format(max) + ": " + text);
        }
        return value;
    }

    int integer(String name, int defaultValue, int min, int max) {
        double value = number(name, defaultValue, min, max);
        if (value != Math.rint(value)) {
            throw new IllegalArgumentException(name + " has to be a whole number: " + values.get(name));
        }
        return (int) value;
    }

    /** @return null if it is not given */
    Integer level(WFlat flat, String name) {
        return StringUtils.isBlank(values.get(name)) ? null : integer(name, 0, flat.getSeaLevel(), 255);
    }

    /** Places like "10;20 30;40;65", the third number is the height of the water. */
    List<Point> points(String name) {
        List<Point> points = new ArrayList<>();
        for (String text : StringUtils.split(StringUtils.defaultString(values.get(name)))) {
            String[] parts = text.split(";");
            if (parts.length < 2 || parts.length > 3) {
                throw invalidPoint(name, text, null);
            }
            try {
                points.add(new Point(
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1]),
                        parts.length == 3 ? Integer.valueOf(parts[2]) : null));
            } catch (NumberFormatException e) {
                throw invalidPoint(name, text, e);
            }
        }
        return points;
    }

    Point point(String name) {
        List<Point> points = points(name);
        if (points.size() != 1) {
            throw new IllegalArgumentException(name + " has to be one place in the world, e.g. \"10;20\"");
        }
        return points.getFirst();
    }

    int seed() {
        return Long.hashCode(NumberUtils.toLong(StringUtils.trim(values.get("seed")), 0));
    }

    /** @return null to keep the surface as it is */
    Integer material(WFlat flat, String name, String defaultBlock) {
        String block = StringUtils.defaultIfBlank(values.get(name), defaultBlock);
        return block == null ? null : flat.resolveMaterial(block.trim());
    }

    private static IllegalArgumentException invalidPoint(String name, String text, NumberFormatException cause) {
        return new IllegalArgumentException(
                name + " has to contain places in the world like \"10;20\" or \"10;20;65\": " + text, cause);
    }

    private static String format(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }
}
