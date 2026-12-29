package de.mhus.nimbus.world.shared.db;

import de.mhus.nimbus.shared.schema.BaselineAnchorMigration;
import de.mhus.nimbus.shared.schema.SchemaMigrationSource;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * All migrations of the world database in ascending id order. To add one, write a
 * {@code SchemaMigration} and append it here.
 */
@Component
public class WorldSchemaMigrations implements SchemaMigrationSource {

    private static final List<Registered> MIGRATIONS =
            List.of(new Registered("2026-12-29_001", BaselineAnchorMigration.class));

    @Override
    public List<Registered> migrations() {
        return MIGRATIONS;
    }

    @Override
    public String sourceName() {
        return "world";
    }
}
