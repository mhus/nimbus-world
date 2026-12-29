package de.mhus.nimbus.world.shared.document;

import org.apache.commons.lang3.StringUtils;

/**
 * Address of a document inside a world or collection: {@code collection/name}.
 * The name may contain further slashes, e.g. {@code lore/mill/henrik}.
 */
public record DocumentPath(String collection, String name) {

    /**
     * Parse a complete document path.
     *
     * @throws IllegalArgumentException if collection or name is missing
     */
    public static DocumentPath parse(String path) {
        String value = StringUtils.trimToEmpty(path);
        int slash = value.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException(
                    "path must be 'collection/name', e.g. 'lore/mill/henrik', but was '" + value + "'");
        }
        for (String segment : value.split("/", -1)) {
            if (StringUtils.isBlank(segment)) {
                throw new IllegalArgumentException("path contains an empty segment: '" + value + "'");
            }
        }
        return new DocumentPath(value.substring(0, slash), value.substring(slash + 1));
    }

    @Override
    public String toString() {
        return collection + "/" + name;
    }
}
