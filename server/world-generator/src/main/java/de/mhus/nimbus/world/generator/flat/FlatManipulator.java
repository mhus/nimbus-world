package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.world.shared.generator.WFlat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Interface for WFlat terrain manipulators.
 * Manipulators modify a flat terrain in a specific region.
 * <p>
 * Implementations should be Spring @Component beans.
 * They will be automatically discovered by FlatManipulatorService.
 */
public interface FlatManipulator {

    /**
     * Get the unique name of this manipulator.
     * This name is used to reference the manipulator in jobs and API calls.
     *
     * @return Manipulator name (e.g., "raise", "lower", "flatten", "smooth")
     */
    String getName();

    /** What it does, for people and agents that have to choose one. */
    String getDescription();

    List<FlatParameter> getParameters();

    /** Whether parameters are passed on, then {@link #requireKnownParameters} has to check them. */
    default boolean acceptsOtherParameters() {
        return false;
    }

    /** A wrong name would silently run the manipulator with the default. */
    default void requireKnownParameters(Set<String> names) {
        if (acceptsOtherParameters()) {
            return;
        }
        List<String> known = getParameters().stream().map(FlatParameter::name).toList();
        for (String name : names) {
            if (!known.contains(name)) {
                throw new IllegalArgumentException(
                        "Unknown parameter " + name + " of " + getName() + ". Available: " + String.join(", ", known));
            }
        }
    }

    /**
     * Add values that are derived from the ground, e.g. the height of water. They are part of the result, so that the
     * operation can be repeated or continued in the next hex.
     */
    default Map<String, String> complete(WFlat flat, Map<String, String> parameters) {
        return parameters;
    }

    /** Whether it always works on the whole hex, whatever region is passed. */
    default boolean isWholeHex() {
        return false;
    }

    /** Whether the terrain before does not matter, then its extra blocks like water are removed. */
    default boolean isReplacing() {
        return false;
    }

    /** Whether it only changes the flat and respects its protected columns, so that it can be used step by step. */
    default boolean isStepwise() {
        return true;
    }

    /**
     * Execute the manipulation on a WFlat region.
     *
     * @param flat The WFlat to manipulate (will be modified in place)
     * @param x X coordinate of the region start (relative to flat, 0-based)
     * @param z Z coordinate of the region start (relative to flat, 0-based)
     * @param sizeX Width of the region to manipulate
     * @param sizeZ Height of the region to manipulate
     * @param parameters Manipulator-specific parameters (e.g., height, strength, pattern)
     * @throws IllegalArgumentException if parameters are invalid or region is out of bounds
     */
    void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters);
}
