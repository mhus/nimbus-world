package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;

/**
 * Background sound of a hex, stored as JSON in its parameters.
 *
 * @param path   asset path, e.g. 'r:audio/ambient/forest.ogg'
 * @param loop   true to repeat it, false to play it once when a player enters the hex
 * @param volume from 0 to 1
 */
public record HexAudio(String path, Boolean loop, Double volume) {

    public HexAudio {
        if (StringUtils.isBlank(path) || path.contains("?")) {
            throw new IllegalArgumentException("The sound needs an asset path without parameters: " + path);
        }
        loop = Boolean.TRUE.equals(loop);
        volume = Objects.requireNonNullElse(volume, 1.0);
        if (volume < 0 || volume > 1) {
            throw new IllegalArgumentException("The volume is a value from 0 to 1: " + volume);
        }
    }

    /** Path with the parameters the client understands. */
    @JsonIgnore
    public String clientPath() {
        return path + "?volume=" + volume + (loop ? "&loop" : "");
    }
}
