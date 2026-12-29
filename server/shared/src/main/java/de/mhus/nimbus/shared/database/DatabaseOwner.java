package de.mhus.nimbus.shared.database;

import java.util.Set;

/**
 * The application family a database belongs to. Declared in code, so that a
 * wrong connection string is detected.
 */
@SuppressWarnings("PMD.ImplicitFunctionalInterface") // implemented by named classes
public interface DatabaseOwner {

    /** Stable short name stored in the database. Never change a released one. */
    String owner();

    /**
     * Collections that only other applications create. A database without
     * identity containing one of them is not claimed.
     */
    default Set<String> foreignCollections() {
        return Set.of();
    }
}
