package de.mhus.nimbus.shared.schema;

/** State of one migration marker. */
public enum SchemaMigrationState {
    /** The migration ran successfully. */
    APPLIED,
    /** Marked as done without running, because the database was new. */
    BASELINED,
    /** The migration failed and is retried on the next boot. */
    FAILED
}
