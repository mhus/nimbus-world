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
 * from. Assets of a zone belong to its main world, so the maps of a zone have their own folder there.
 */
@Service
@RequiredArgsConstructor
public class HexMapImageService {

    private static final String CREATOR = "hex-map";

    private final SAssetService assetService;
    private final WWorldService worldService;

    /**
     * @param path      asset with the prefix of its collection, a map always belongs to the world
     * @param createdAt when it was drawn, null if unknown
     */
    public record HexMapImage(String path, Instant createdAt) {}

    /** What players in this epoch see. Old images of the flats are used as long as there is no map. */
    public Optional<HexMapImage> find(WorldId worldId, HexVector2 position, int epoch) {
        return Stream.concat(epochPaths(worldId, position, epoch), Stream.of(folderOf(worldId, position) + "level.png"))
                .map(path -> findImage(worldId, path))
                .flatMap(Optional::stream)
                .findFirst();
    }

    /** Only the map that was generated for this epoch. */
    public Optional<HexMapImage> findGenerated(WorldId worldId, HexVector2 position, int epoch) {
        return findImage(worldId, pathOf(worldId, position, epoch));
    }

    /**
     * Replaces the map of this epoch.
     *
     * @param readAt when reading the world began, later changes of the world may be missing on the map
     */
    public HexMapImage save(WorldId worldId, HexVector2 position, int epoch, byte[] png, Instant readAt) {
        String path = pathOf(worldId, position, epoch);
        ByteArrayInputStream content = new ByteArrayInputStream(png);
        SAsset saved = assetService
                .findByPath(worldId, path)
                .map(existing -> assetService.updateContent(existing, content))
                .orElseGet(() -> assetService.saveAsset(worldId.toMainWorld(), path, content, CREATOR, null));
        return toImage(path, assetService.updateContentTime(saved, readAt));
    }

    private Stream<String> epochPaths(WorldId worldId, HexVector2 position, int epoch) {
        return Stream.concat(
                        Stream.of(epoch),
                        worldService.getEpochOrder(worldId.getId(), epoch).stream()
                                .map(WEpochMeta::getEpoch))
                .distinct()
                .flatMap(current -> Stream.of(
                        pathOf(worldId, position, current), folderOf(worldId, position) + current + "_level.png"));
    }

    private Optional<HexMapImage> findImage(WorldId worldId, String path) {
        return assetService.findByPath(worldId, path).filter(SAsset::isEnabled).map(asset -> toImage(path, asset));
    }

    private static HexMapImage toImage(String path, SAsset asset) {
        return new HexMapImage(path, asset.getUpdatedAt() == null ? asset.getCreatedAt() : asset.getUpdatedAt());
    }

    private static String pathOf(WorldId worldId, HexVector2 position, int epoch) {
        return folderOf(worldId, position) + epoch + ".png";
    }

    private static String folderOf(WorldId worldId, HexVector2 position) {
        return (worldId.isZone() ? "w:map/zones/" + worldId.getZone() + "/" : "w:map/") + position.getQ() + "_"
                + position.getR() + "/";
    }
}
