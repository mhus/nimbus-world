package de.mhus.nimbus.world.generator.flora;

import de.mhus.nimbus.generated.types.HexVector2;
import java.util.Locale;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * Groups of the blocks of plants. They consist of the origin, the hex, the name of the plant and something that makes
 * them unique.
 */
@UtilityClass
public class PlantGroup {

    /** Belongs to the biome of its hex and is replaced when that is generated again. */
    private static final String GENERATED = "gf_";

    /** Was put there on purpose. */
    private static final String PLACED = "gp_";

    private static final int ID_LENGTH = 6;

    /** Start of the groups of all generated plants of a hex. */
    public static String generatedPrefixOf(int hexQ, int hexR) {
        return prefixOf(GENERATED, hexQ, hexR);
    }

    public static String generated(int hexQ, int hexR, String plant, int index) {
        return generatedPrefixOf(hexQ, hexR) + plant + "_" + index;
    }

    public static String placed(HexVector2 hex, String plant) {
        return prefixOf(PLACED, hex.getQ(), hex.getR()) + plant + "_"
                + RandomStringUtils.insecure().nextAlphanumeric(ID_LENGTH).toLowerCase(Locale.ROOT);
    }

    public static boolean isGenerated(String group) {
        return StringUtils.startsWith(group, GENERATED);
    }

    public static boolean isPlant(String group) {
        return isGenerated(group) || StringUtils.startsWith(group, PLACED);
    }

    /** Hex of a group as it is written there. */
    public static String hexOf(String group) {
        return group.substring(0, StringUtils.ordinalIndexOf(group, "_", 3));
    }

    /** Name of the plant of a group. */
    public static String plantOf(String group) {
        return group.substring(StringUtils.ordinalIndexOf(group, "_", 3) + 1, group.lastIndexOf('_'));
    }

    private static String prefixOf(String origin, int hexQ, int hexR) {
        return origin + Integer.toHexString(hexQ) + "_" + Integer.toHexString(hexR) + "_";
    }
}
