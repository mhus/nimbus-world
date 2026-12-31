package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Images of the map, one asset per hex and epoch. An epoch without an own image shows the one of the epoch it descends
 * from.
 */
@Service
@RequiredArgsConstructor
public class HexMapImageService {

    private static final String CREATOR = "hex-map";

    private final SAssetService assetService;
    private final WWorldService worldService;

    /**
     * @param path      asset with the prefix of its collection, a map always belongs to the world
     * @param createdAt null if unknown
     */
    public record HexMapImage(String path, Instant createdAt) {}

    /** What players in this epoch see. Old images of the flats are used as long as there is no map. */
    public Optional<HexMapImage> find(WorldId worldId, HexVector2 position, int epoch) {
        return Stream.concat(epochPaths(worldId, position, epoch), Stream.of(folderOf(position) + "level.png"))
                .map(path -> findImage(worldId, path))
                .flatMap(Optional::stream)
                .findFirst();
    }

    /** Only the map that was generated for this epoch. */
    public Optional<HexMapImage> findGenerated(WorldId worldId, HexVector2 position, int epoch) {
        return findImage(worldId, pathOf(position, epoch));
    }

    /** Replaces the map of this epoch. The new one is stored first, so that there is always an image. */
    public HexMapImage save(WorldId worldId, HexVector2 position, int epoch, byte[] png) {
        String path = pathOf(position, epoch);
        Optional<SAsset> old = assetService.findByPath(worldId, path);
        SAsset saved =
                assetService.saveAsset(worldId.toBaseWorldId(), path, new ByteArrayInputStream(png), CREATOR, null);
        old.ifPresent(assetService::delete);
        return new HexMapImage(path, saved.getCreatedAt());
    }

    private Stream<String> epochPaths(WorldId worldId, HexVector2 position, int epoch) {
        return Stream.concat(
                        Stream.of(epoch),
                        worldService.getEpochOrder(worldId.getId(), epoch).stream()
                                .map(WEpochMeta::getEpoch))
                .distinct()
                .flatMap(current -> Stream.of(pathOf(position, current), folderOf(position) + current + "_level.png"));
    }

    private Optional<HexMapImage> findImage(WorldId worldId, String path) {
        return assetService
                .findByPath(worldId, path)
                .filter(SAsset::isEnabled)
                .map(asset -> new HexMapImage(path, asset.getCreatedAt()));
    }

    private static String pathOf(HexVector2 position, int epoch) {
        return folderOf(position) + epoch + ".png";
    }

    private static String folderOf(HexVector2 position) {
        return "w:map/" + position.getQ() + "_" + position.getR() + "/";
    }
}
