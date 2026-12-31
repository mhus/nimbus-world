package de.mhus.nimbus.world.shared.world;

/** Redis message payload for the "hex.changed" channel of a world: a setting of a hex was changed. */
public record HexChangedMessage(int q, int r, Setting setting) {

    public static final String CHANNEL = "hex.changed";

    public enum Setting {
        TITLE,
        WEATHER,
        AUDIO
    }
}
