package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.shared.utils.CastUtil;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatPainter;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Roughen manipulator.
 * Adds random variation to terrain heights, creating a rougher, more natural appearance.
 * Uses FlatPainter's fillRectangle() method with a random painter.
 * <p>
 * Parameters:
 * - level: Maximum random height variation to add (default: 5)
 */
@Component
@Slf4j
public class RoughenManipulator implements FlatManipulator {

    public static final String NAME = "roughen";
    public static final String PARAM_LEVEL = "level";

    private static final int DEFAULT_LEVEL = 5;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Add random heights.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(PARAM_LEVEL, "Maximum height added, 1 to 50", DEFAULT_LEVEL), FlatParameter.seed());
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        log.debug("Roughening terrain: region=({},{},{},{})", x, z, sizeX, sizeZ);

        // Parse parameters
        int level = parseIntParameter(parameters, PARAM_LEVEL, DEFAULT_LEVEL);
        long seed = CastUtil.tolong(parameters.get(FlatParameter.SEED), System.currentTimeMillis());

        // Clamp level to reasonable range (1-50)
        level = Math.max(1, Math.min(50, level));

        // Create FlatPainter with a random painter
        FlatPainter painter = new FlatPainter(flat);
        painter.setPainter(FlatPainter.randomAdditive(new Random(seed)));

        int x2 = x + sizeX - 1;
        int z2 = z + sizeZ - 1;

        // Apply random additive effect using fillRectangle
        painter.fillRectangle(x, z, x2, z2, level);

        log.info("Terrain roughened: region=({},{},{},{}), level={}", x, z, sizeX, sizeZ, level);
    }

    private int parseIntParameter(Map<String, String> parameters, String name, int defaultValue) {
        if (parameters == null || !parameters.containsKey(name)) {
            return defaultValue;
        }

        try {
            return Integer.parseInt(parameters.get(name));
        } catch (NumberFormatException e) {
            log.warn("Invalid integer parameter '{}': {}, using default: {}", name, parameters.get(name), defaultValue);
            return defaultValue;
        }
    }
}
