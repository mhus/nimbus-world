package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Sounds of a collection together with their origin. */
@Service
@RequiredArgsConstructor
public class AudioLibraryService {

    private static final String CATEGORY = "audio";

    private final SAssetService assetService;

    private enum Format {
        OGG(".ogg", "audio/ogg"),
        MP3(".mp3", "audio/mpeg"),
        WAV(".wav", "audio/wav");

        private final String extension;
        private final String mimeType;

        Format(String extension, String mimeType) {
            this.extension = extension;
            this.mimeType = mimeType;
        }

        private boolean matches(byte[] content) {
            return switch (this) {
                case OGG -> startsWith(content, "OggS");
                case WAV -> startsWith(content, "RIFF");
                case MP3 ->
                    startsWith(content, "ID3")
                            || content.length > 1 && content[0] == (byte) 0xFF && (content[1] & 0xE0) == 0xE0;
            };
        }

        private static boolean startsWith(byte[] content, String magic) {
            byte[] bytes = magic.getBytes(StandardCharsets.US_ASCII);
            return content.length >= bytes.length && Arrays.equals(content, 0, bytes.length, bytes, 0, bytes.length);
        }
    }

    /** @param overwrite replace an existing sound, otherwise it is refused */
    public SAsset store(
            WorldId collection,
            String path,
            byte[] content,
            TextureLibraryService.Origin origin,
            String description,
            boolean overwrite,
            String createdBy) {
        Format format = Arrays.stream(Format.values())
                .filter(candidate -> StringUtils.endsWithIgnoreCase(path, candidate.extension))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("A sound ends with .ogg, .mp3 or .wav: " + path));
        if (!format.matches(content)) {
            throw new IllegalArgumentException("The content is not " + format + ": " + path);
        }
        AssetMetadata metadata = AssetMetadata.builder()
                .mimeType(format.mimeType)
                .category(CATEGORY)
                .extension(format.extension)
                .description(description)
                .build();
        origin.applyTo(metadata);

        Optional<SAsset> existing = assetService.findByPath(collection, path);
        if (existing.isEmpty()) {
            return assetService.saveAsset(collection, path, new ByteArrayInputStream(content), createdBy, metadata);
        }
        if (!overwrite) {
            throw new IllegalArgumentException("Sound exists already: " + path);
        }
        SAsset updated = assetService.updateContent(existing.get(), new ByteArrayInputStream(content));
        return assetService.updateMetadata(updated, metadata).orElseThrow();
    }
}
