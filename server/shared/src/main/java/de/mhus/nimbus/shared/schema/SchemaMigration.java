package de.mhus.nimbus.shared.schema;

/**
 * One data migration: a plain class, not a Spring bean. It runs before the
 * repository layer exists, so it only gets collection level access.
 *
 * <p>{@link #up} must be idempotent: a lease taken over from a crashed pod or a
 * retry after a partial failure replays it. Prefer self-emptying filters.
 *
 * <p>Implementations are public and have a public no-argument constructor.
 */
@SuppressWarnings("PMD.ImplicitFunctionalInterface") // implemented by named classes
public interface SchemaMigration {

    /** Performs the migration. Throwing aborts the run and fails the boot. */
    void up(SchemaMigrationContext context);
}
