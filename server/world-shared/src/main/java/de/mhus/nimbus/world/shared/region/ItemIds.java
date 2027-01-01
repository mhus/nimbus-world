package de.mhus.nimbus.world.shared.region;

import java.util.Locale;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * Ids of the items players own. A stack has the id of its template ("wood"),
 * a unique item has its own one that starts with the template ("iron_sword~k3f9x2ab7q").
 */
@UtilityClass
public class ItemIds {

    private static final String SEPARATOR = "~";
    private static final int RANDOM_LENGTH = 10;

    public static String newInstanceId(String templateId) {
        return templateId
                + SEPARATOR
                + RandomStringUtils.secure().nextAlphanumeric(RANDOM_LENGTH).toLowerCase(Locale.ROOT);
    }

    public static boolean isInstance(String itemId) {
        return StringUtils.contains(itemId, SEPARATOR);
    }

    /** The template of a unique item, a stack is its own template */
    public static String templateOf(String itemId) {
        return StringUtils.substringBefore(itemId, SEPARATOR);
    }
}
