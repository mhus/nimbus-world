package de.mhus.nimbus.shared.schema;

import java.util.List;

/**
 * The migrations one database needs. Every application declares at least one
 * source; no source is a boot failure.
 *
 * <p>Ids have the format {@code YYYY-MM-DD_NNN}, are unique across all sources
 * and are never changed once released.
 */
@SuppressWarnings("PMD.ImplicitFunctionalInterface") // implemented by named classes
public interface SchemaMigrationSource {

    /** The migrations in ascending id order. */
    List<Registered> migrations();

    /** Name used in log messages. */
    default String sourceName() {
        return getClass().getSimpleName();
    }

    /**
     * One entry of the list.
     *
     * @param runOnBaseline run even if the database carries no marker yet. Use it
     *        when skipping the migration on an old, unmarked database (restored
     *        backup) could not be corrected later.
     */
    record Registered(String id, Class<? extends SchemaMigration> type, boolean runOnBaseline) {

        public Registered(String id, Class<? extends SchemaMigration> type) {
            this(id, type, false);
        }
    }
}
