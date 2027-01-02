package de.mhus.nimbus.world.player.ws.handlers;

import lombok.experimental.UtilityClass;

/** How many chunks a client can ask for at once, the numbers come from the client. */
@UtilityClass
public class ChunkRequestLimit {

    /** Chunks in every direction around the player, the client uses 2. */
    public static final int MAX_RANGE = 16;

    public static final int MAX_CHUNKS = (2 * MAX_RANGE + 1) * (2 * MAX_RANGE + 1);
}
