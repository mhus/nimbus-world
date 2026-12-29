package de.mhus.nimbus.shared.schema;

/**
 * Does nothing. It is the first entry of every migration list and makes an
 * existing database known to the framework before the first real migration.
 */
public final class BaselineAnchorMigration implements SchemaMigration {

    @Override
    public void up(SchemaMigrationContext context) {
        // intentionally empty
    }
}
