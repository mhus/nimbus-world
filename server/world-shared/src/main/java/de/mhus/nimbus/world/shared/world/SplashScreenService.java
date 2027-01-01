package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Pictures shown while a world, one of its epochs or a zone is loading. */
@Service
@RequiredArgsConstructor
public class SplashScreenService {

    private final WWorldService worldService;
    private final SAssetService assetService;

    /**
     * The splash screen to show. A picture of the epoch goes before the one of the world. A zone shows its own in all
     * epochs, without one that of its main world. A loaded zone has the epochs of the main world, so its own picture
     * is only the one of its public data.
     *
     * @param world   world, zone or instance that is loading
     * @param epoch   epoch of the instance
     */
    public SplashScreen resolve(WWorld world, int epoch) {
        WorldId worldId = WorldId.unchecked(world.getWorldId());
        if (!worldId.isZone()) {
            return ofWorld(world, epoch);
        }
        SplashScreen own = ofWorld(world.getPublicData());
        if (own.isPresent()) {
            return own;
        }
        return worldService
                .getByWorldId(worldId.toMainWorld())
                .map(main -> ofWorld(main, epoch))
                .orElse(SplashScreen.NONE);
    }

    /**
     * Set the splash screen of a world or zone, one without a picture removes it.
     *
     * @param epoch only for this epoch, null for the whole world. Not for a zone, epochs belong to its main world
     * @throws IllegalArgumentException if the world, the epoch or an asset does not exist
     */
    public void save(WorldId worldId, Integer epoch, SplashScreen splashScreen) {
        if (epoch != null && worldId.isZone()) {
            throw new IllegalArgumentException("A zone has one splash screen for all epochs: " + worldId);
        }
        Stream.of(splashScreen.image(), splashScreen.audio())
                .filter(Objects::nonNull)
                .filter(path -> assetService.findByPath(worldId, path).isEmpty())
                .findFirst()
                .ifPresent(path -> {
                    throw new IllegalArgumentException("Asset not found: " + path);
                });
        worldService
                .updateWorld(worldId, world -> {
                    if (epoch == null) {
                        apply(world, splashScreen);
                    } else {
                        apply(world, epoch, splashScreen);
                    }
                })
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
    }

    private static void apply(WWorld world, SplashScreen splashScreen) {
        WorldInfo info = world.getPublicData();
        if (info == null) {
            throw new IllegalArgumentException("World has no public data: " + world.getWorldId());
        }
        info.setSplashScreen(splashScreen.image());
        info.setSplashScreenAudio(splashScreen.audio());
    }

    private static void apply(WWorld world, int epoch, SplashScreen splashScreen) {
        List<WEpochMeta> epochs = new ArrayList<>(epochs(world));
        WEpochMeta meta = epochs.stream()
                .filter(candidate -> candidate.getEpoch() == epoch)
                .findFirst()
                .orElseThrow(() ->
                        new IllegalArgumentException("Epoch " + epoch + " does not exist in " + world.getWorldId()));
        meta.setSplashScreen(splashScreen.image());
        meta.setSplashScreenAudio(splashScreen.audio());
        world.setEpoches(epochs);
    }

    private static SplashScreen ofWorld(WWorld world, int epoch) {
        return epochs(world).stream()
                .filter(meta -> meta.getEpoch() == epoch)
                .map(meta -> new SplashScreen(meta.getSplashScreen(), meta.getSplashScreenAudio()))
                .filter(SplashScreen::isPresent)
                .findFirst()
                .orElseGet(() -> ofWorld(world.getPublicData()));
    }

    private static SplashScreen ofWorld(WorldInfo info) {
        return info == null ? SplashScreen.NONE : new SplashScreen(info.getSplashScreen(), info.getSplashScreenAudio());
    }

    private static List<WEpochMeta> epochs(WWorld world) {
        return Objects.requireNonNullElse(world.getEpoches(), List.of());
    }
}
