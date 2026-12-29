package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Textures of a collection together with their origin. */
@Service
@RequiredArgsConstructor
public class TextureLibraryService {

    private static final String MIME_TYPE = "image/png";

    private final SAssetService assetService;

    /**
     * Where a texture comes from, all values are required.
     *
     * @param source  URL or description of the origin
     * @param license e.g. 'CC BY-SA 4.0'
     */
    public record Origin(String source, String author, String license) {

        public Origin {
            if (StringUtils.isAnyBlank(source, author, license)) {
                throw new IllegalArgumentException("source, author and license are required");
            }
        }
    }

    /**
     * Store a PNG.
     *
     * @param properties additional metadata, e.g. the prompt of a generated texture
     * @param overwrite  replace an existing texture, otherwise it is refused
     */
    public SAsset store(
            WorldId collection,
            String path,
            byte[] png,
            Origin origin,
            Map<String, Object> properties,
            boolean overwrite,
            String createdBy) {
        if (!StringUtils.endsWithIgnoreCase(path, ".png")) {
            throw new IllegalArgumentException("A texture path ends with .png: " + path);
        }
        BufferedImage image = read(new ByteArrayInputStream(png))
                .orElseThrow(() -> new IllegalArgumentException("Not a readable image: " + path));
        AssetMetadata metadata = AssetMetadata.builder()
                .mimeType(MIME_TYPE)
                .category("textures")
                .extension(".png")
                .width(image.getWidth())
                .height(image.getHeight())
                .build();
        setOrigin(metadata, origin);
        properties.forEach(metadata::setProperty);

        Optional<SAsset> existing = assetService.findByPath(collection, path);
        if (existing.isEmpty()) {
            return assetService.saveAsset(collection, path, new ByteArrayInputStream(png), createdBy, metadata);
        }
        if (!overwrite) {
            throw new IllegalArgumentException("Texture exists already: " + path);
        }
        SAsset updated = assetService.updateContent(existing.get(), new ByteArrayInputStream(png));
        return assetService.updateMetadata(updated, metadata).orElseThrow();
    }

    /**
     * Set the origin of existing assets. Nothing is changed if one of them is missing.
     *
     * @return number of changed assets
     */
    public int setOrigin(WorldId collection, List<String> paths, Origin origin) {
        List<SAsset> assets = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String path : paths) {
            assetService.findByPath(collection, path).ifPresentOrElse(assets::add, () -> missing.add(path));
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(
                    "Assets not found: " + StringUtils.abbreviate(String.join(", ", missing), 1000));
        }
        for (SAsset asset : assets) {
            AssetMetadata metadata =
                    asset.getPublicData() == null ? AssetMetadata.builder().build() : asset.getPublicData();
            setOrigin(metadata, origin);
            assetService.updateMetadata(asset, metadata);
        }
        return assets.size();
    }

    /** Image of a texture, empty if it is missing or cannot be read. */
    public Optional<BufferedImage> findImage(WorldId collection, String path) {
        return assetService.findByPath(collection, path).flatMap(asset -> read(assetService.loadContent(asset)));
    }

    private static void setOrigin(AssetMetadata metadata, Origin origin) {
        metadata.setSource(origin.source());
        metadata.setAuthor(origin.author());
        metadata.setLicense(origin.license());
        metadata.setLicenseFixed(true);
    }

    private static Optional<BufferedImage> read(InputStream content) {
        if (content == null) {
            return Optional.empty();
        }
        try (content) {
            return Optional.ofNullable(ImageIO.read(content));
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
