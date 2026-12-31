package de.mhus.nimbus.world.shared.world;

/**
 * Redis message payload for the "hex.weather" channel of a world: change the running weather of a hex.
 *
 * @param durationSeconds how long it lasts until the simulation goes on
 */
public record HexWeatherNowMessage(int q, int r, String scenario, int durationSeconds) {

    public static final String CHANNEL = "hex.weather";
}
