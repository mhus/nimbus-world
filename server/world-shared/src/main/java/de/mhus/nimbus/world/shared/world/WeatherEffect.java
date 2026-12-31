package de.mhus.nimbus.world.shared.world;

import java.util.Objects;

/**
 * What a weather does to a player, as factors of the normal value: 1 changes nothing.
 *
 * @param speed   walking speed, only without a roof
 * @param thirst  how fast thirst rises
 * @param stamina how fast stamina recovers
 */
public record WeatherEffect(Double speed, Double thirst, Double stamina) {

    /** Weather without effect. */
    public static final WeatherEffect NONE = new WeatherEffect(null, null, null);

    public WeatherEffect {
        speed = Objects.requireNonNullElse(speed, 1.0);
        thirst = Objects.requireNonNullElse(thirst, 1.0);
        stamina = Objects.requireNonNullElse(stamina, 1.0);
    }
}
