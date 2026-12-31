package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;

/**
 * Redis message payload for the "epoch.switch" channel of a world: one of its instances goes to another epoch. The
 * channel belongs to the world, all of its instances listen to it.
 *
 * @param epoch      the new epoch
 * @param instanceId full worldId of the instance, e.g. "ymir:Mist::abc"
 */
public record EpochSwitchMessage(int epoch, String instanceId) {

    public static final String CHANNEL = "epoch.switch";

    /** Every instance has its own epoch, the others stay as they are. The zones go on together with the main world. */
    public boolean concerns(WorldId worldId) {
        return worldId != null
                && instanceId != null
                && worldId.getFullMainInstance()
                        .equals(WorldId.unchecked(instanceId).getFullMainInstance());
    }
}
