package de.mhus.nimbus.world.shared.gameplay;

import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

/**
 * What it takes to use something, e.g. "adrenaline:100" or "mana:20".
 *
 * @param vital  type of the vital value
 * @param amount is taken from its current value
 */
@Slf4j
public record VitalCost(String vital, double amount) {

    /**
     * Parse a comma-separated list, invalid ones are left out.
     *
     * @param definitions e.g. "adrenaline:100,mana:20", may be null
     */
    public static List<VitalCost> parseAll(String definitions) {
        List<VitalCost> costs = new ArrayList<>();
        for (String definition : StringUtils.split(StringUtils.defaultString(definitions), ',')) {
            String vital = StringUtils.substringBefore(definition, ":").trim();
            try {
                double amount = Double.parseDouble(
                        StringUtils.substringAfter(definition, ":").trim());
                if (!vital.isEmpty() && amount > 0) costs.add(new VitalCost(vital, amount));
            } catch (NumberFormatException e) {
                log.warn("Invalid cost '{}'", definition);
            }
        }
        return costs;
    }
}
