package de.mhus.nimbus.world.generator.composer.biome;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.world.generator.composer.area.Area;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Biome extends Area {
    private BiomeType type;
    private Map<String, String> parameters;

    /**
     * Fixed hexes of the biome like "0;0". Without them the composer looks for a place by positions, size and shape,
     * which are rough (random direction and tolerance); with them the biome is placed exactly there.
     */
    private List<String> hexes;

    /** Names of the parameters given by the author, they win over the defaults of type, variation and ground. */
    @JsonIgnore
    private Set<String> givenParameters;

    // Note: Biome uses Area.Composed (no Biome-specific calculated fields yet)

    /**
     * Applies default configuration for this biome type.
     * Override in subclasses for type-specific defaults.
     */
    @Override
    public void applyDefaults() {
        if (type == null) {
            return;
        }

        if (parameters == null) {
            parameters = new HashMap<>();
        }
        if (givenParameters == null) {
            givenParameters = Set.copyOf(parameters.keySet());
        }

        // Apply defaults from BiomeType enum
        Map<String, String> defaults = type.getDefaultParameters();
        if (defaults != null) {
            defaults.forEach(parameters::putIfAbsent);
        }

        // Set default builder
        parameters.putIfAbsent("g_builder", type.getDefaultBuilder());

        // Set default color based on biome type if not already set
        if (!parameters.containsKey("p_color")) {
            String defaultColor = getDefaultColorForType(type);
            if (defaultColor != null) {
                parameters.put("p_color", defaultColor);
            }
        }
    }

    /** Sets a default of a variation; it replaces the default of the type, but not what the author has given. */
    protected void putDefault(String name, String value) {
        if (givenParameters == null || !givenParameters.contains(name)) {
            parameters.put(name, value);
        }
    }

    protected void putDefaults(Map<String, String> defaults) {
        defaults.forEach(this::putDefault);
    }

    /**
     * Returns default color for a biome type.
     */
    private String getDefaultColorForType(BiomeType type) {
        return switch (type) {
            case MOUNTAINS -> "#8B7355"; // Brown
            case FOREST -> "#228B22"; // Forest Green
            case PLAINS -> "#90EE90"; // Light Green
            case DESERT -> "#EDC9AF"; // Desert Sand
            case SWAMP -> "#2F4F2F"; // Dark Green
            case MARSH -> "#556B2F"; // Dark Olive Green
            case COAST -> "#F0E68C"; // Khaki (sandy coast)
            case ISLAND -> "#98FB98"; // Pale Green
            case OCEAN -> "#4682B4"; // Steel Blue
            case TOWN -> "#CD853F"; // Peru (darker brown)
        };
    }

    /**
     * Configures HexGrids for this biome at the given coordinates.
     * Creates FeatureHexGrid configurations with biome-specific parameters.
     * Override in subclasses for specialized grid configuration.
     *
     * @param coordinates List of coordinates assigned to this biome
     */
    @Override
    /**
     * Configures HexGrids for this biome.
     *
     * @deprecated This method is kept for backward compatibility but does nothing.
     *             FeatureHexGrids are now created by BiomeComposer.configureHexGridsForPlacedBiomes()
     *             which registers them in the central HexComposition.featureHexGridRegistry.
     */
    @Deprecated(since = "1.0.0", forRemoval = true)
    public void configureHexGrids(List<HexVector2> coordinates) {
        // No-op: FeatureHexGrids are now managed centrally by BiomeComposer
        // This method is kept for backward compatibility with Filler classes
    }
}
