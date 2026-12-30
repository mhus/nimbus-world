package de.mhus.nimbus.world.shared.world;

import java.util.List;

/**
 * Redis message payload for the "entities.changed" channel of a world. The simulation loads these entities again.
 *
 * @param names entities that were created, changed or deleted
 */
public record EntitiesChangedMessage(List<String> names) {

    public static final String CHANNEL = "entities.changed";
}
