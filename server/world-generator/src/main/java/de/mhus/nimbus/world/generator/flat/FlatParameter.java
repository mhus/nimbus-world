package de.mhus.nimbus.world.generator.flat;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Parameter of a {@link FlatManipulator}.
 *
 * @param defaultValue value if it is omitted, null if it is described or required
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FlatParameter(String name, String description, String defaultValue) {

    public static final String SEED = "seed";

    public static FlatParameter of(String name, String description) {
        return new FlatParameter(name, description, null);
    }

    public static FlatParameter of(String name, String description, Object defaultValue) {
        return new FlatParameter(name, description, String.valueOf(defaultValue));
    }

    /** The same seed gives the same result. */
    public static FlatParameter seed() {
        return of(SEED, "Number that repeats a random result");
    }
}
