package de.mhus.nimbus.world.generator.fauna;

import de.mhus.nimbus.generated.types.HexVector2;
import java.util.Locale;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * Names of the entities of animals. They consist of the origin, the hex, the name of the animal, its group and
 * something that makes them unique.
 */
@UtilityClass
class AnimalNames {

    /** Belongs to the biome of its hex and is replaced when that is generated again. */
    private static final String GENERATED = "gf_";

    /** Was put there on purpose. */
    private static final String PLACED = "gp_";

    /** Start of the names of all generated animals of a hex. */
    static String generatedPrefixOf(int hexQ, int hexR) {
        return GENERATED + hexQ + "_" + hexR + "_";
    }

    static String generatedGroup(int hexQ, int hexR, String animal, int index) {
        return generatedPrefixOf(hexQ, hexR) + animal + "_" + index;
    }

    static String placedGroup(HexVector2 hex, String animal) {
        return PLACED + hex.getQ() + "_" + hex.getR() + "_" + animal + "_" + unique(6);
    }

    static String memberOf(String group) {
        return group + "_" + unique(8);
    }

    static String groupOf(String name) {
        return StringUtils.substringBeforeLast(name, "_");
    }

    /** Name of the animal in its fauna. */
    static String animalOf(String name) {
        return StringUtils.substringBeforeLast(
                name.substring(StringUtils.ordinalIndexOf(name, "_", 3) + 1, name.lastIndexOf('_')), "_");
    }

    private static String unique(int length) {
        return RandomStringUtils.insecure().nextAlphanumeric(length).toLowerCase(Locale.ROOT);
    }
}
