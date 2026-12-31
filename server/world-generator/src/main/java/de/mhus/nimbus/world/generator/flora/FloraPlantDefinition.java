package de.mhus.nimbus.world.generator.flora;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.mhus.nimbus.world.generator.modelbuilder.FloraConstraints;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Definition of a single plant within a flora type.
 * Contains model reference, placement constraints, weight for selection,
 * and optional clustering parameters.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@JsonIgnoreProperties(ignoreUnknown = true)
public class FloraPlantDefinition {

    private String name;
    private String model;
    private List<String> blocks;
    private Map<String, String> parameters;

    @Builder.Default
    private boolean land = false;

    @Builder.Default
    private boolean water = false;

    @Builder.Default
    private boolean sea = false;

    @Builder.Default
    private boolean emerse = false;

    /** Lies on the surface of the water or stands out of it, instead of growing from its bottom */
    @Builder.Default
    private boolean floating = false;

    private Integer maxHeight;
    private Integer minWater;
    private Integer maxWater;

    private String groundGroupPrefix;
    private String onlyGround;
    private String excludedGround;

    @Builder.Default
    private double weight = 1.0;

    private Integer clusterCount;

    @Builder.Default
    private int clusterSpread = 2;

    /**
     * Distance in blocks between two plants of this kind in a generated biome, null if they may touch. Different plants
     * keep the mean of both.
     */
    private Double spacing;

    /** What players get from it, null if it can not be collected */
    private PlantCollect collect;

    /** SpEL condition expression evaluated against placement context (e.g. "groundLevel > 50") */
    private String when;

    /**
     * Convert the inline constraint fields to a {@link FloraConstraints} record.
     */
    public FloraConstraints toConstraints() {
        return new FloraConstraints(
                maxHeight != null ? OptionalInt.of(maxHeight) : OptionalInt.empty(),
                minWater != null ? OptionalInt.of(minWater) : OptionalInt.empty(),
                maxWater != null ? OptionalInt.of(maxWater) : OptionalInt.empty(),
                land,
                water,
                sea,
                emerse);
    }
}
