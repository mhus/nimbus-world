package de.mhus.nimbus.world.shared.world;

import org.apache.commons.lang3.StringUtils;

/**
 * Picture shown while a world is loading.
 *
 * @param image asset path with collection prefix, e.g. 'r:screens/village.png', null for none
 * @param audio asset path of the sound played with it, null for none
 */
public record SplashScreen(String image, String audio) {

    public static final SplashScreen NONE = new SplashScreen(null, null);

    /** A sound without a picture is not a splash screen, so it is dropped. */
    public SplashScreen {
        image = StringUtils.trimToNull(image);
        audio = image == null ? null : StringUtils.trimToNull(audio);
    }

    public boolean isPresent() {
        return image != null;
    }
}
