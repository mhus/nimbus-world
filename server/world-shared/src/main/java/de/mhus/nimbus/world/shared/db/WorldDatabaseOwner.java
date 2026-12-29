package de.mhus.nimbus.world.shared.db;

import de.mhus.nimbus.shared.database.DatabaseOwner;
import java.util.Set;
import org.springframework.stereotype.Component;

/** The database shared by all world servers. */
@Component
public class WorldDatabaseOwner implements DatabaseOwner {

    @Override
    public String owner() {
        return "world";
    }

    @Override
    public Set<String> foreignCollections() {
        return Set.of("uWorlds", "users", "sectors");
    }
}
