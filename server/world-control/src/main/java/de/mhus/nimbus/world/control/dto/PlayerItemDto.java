package de.mhus.nimbus.world.control.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import lombok.Builder;

/**
 * An item as its player sees it, a stack or a unique one. Shows only what the player may know, never the server
 * properties.
 *
 * @param stacked whether all pieces are the same and only counted, otherwise every piece is an item of its own
 * @param wearableSlots groups of slots where it can be worn
 * @param twoHanded whether it needs both hands of a pair
 * @param shortcut whether it can be assigned to a shortcut
 * @param condition 1 = new, 0 = broken, null if it does not wear out
 * @param values what it does in its current condition
 * @param buyPrice what a trader wants for one, only in a trade
 * @param sellPrice what a trader pays for one, only in a trade
 */
@Builder(toBuilder = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlayerItemDto(
        String itemId,
        String title,
        String itemType,
        String texture,
        String description,
        int amount,
        boolean stacked,
        List<String> wearableSlots,
        boolean twoHanded,
        boolean shortcut,
        Double condition,
        Values values,
        Long buyPrice,
        Long sellPrice) {

    /**
     * Values that the item does not have are null.
     *
     * @param damage by its type, e.g. physical or heat
     * @param defense by the type of the damage
     * @param rangeMin a target that is nearer can not be hit
     * @param rangeFalloff share of the hit chance that is lost at the full range
     * @param areaRadius everybody around the target is hit
     * @param areaDelay seconds until the area is hit
     * @param areaDuration seconds the area is hit again and again
     * @param areaInterval seconds between two hits of such an area
     * @param resistances share of the damage over time that is taken away, by its type, e.g. poison
     * @param hitEffects effects on the one who is hit
     * @param damagePercent share that is added to the whole damage, by its type
     * @param maxVitals     added to the maximum of a vital value, by its type, e.g. health
     * @param shape         whether the user looks like somebody else as long as it works
     * @param costs         what every use takes from the vital values, by their type, e.g. adrenaline
     * @param seconds how long it works after it has been used, e.g. a raised shield, null if it works while it is worn
     */
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Values(
            Map<String, Double> damage,
            Double accuracy,
            Double critChance,
            Double rangeMin,
            Double range,
            Double rangeFalloff,
            Double areaRadius,
            Double areaDelay,
            Double areaDuration,
            Double areaInterval,
            Map<String, Double> defense,
            Double evasion,
            Map<String, Double> resistances,
            List<HitEffect> hitEffects,
            Map<String, Double> damagePercent,
            Map<String, Double> maxVitals,
            Boolean shape,
            Map<String, Double> costs,
            Double seconds) {}

    /**
     * What a hit may do to the one who is hit besides the damage.
     *
     * @param stat   e.g. paralyze.move or physical.defense
     * @param chance 0-1
     */
    public record HitEffect(String stat, double value, double seconds, double chance) {}
}
