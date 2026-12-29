package de.mhus.nimbus.world.generator.texture;

import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.shared.settings.SettingString;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.ai.image.AiImage;
import de.mhus.nimbus.world.ai.image.AiImageException;
import de.mhus.nimbus.world.ai.image.AiImageModel;
import de.mhus.nimbus.world.ai.image.AiImageOptions;
import de.mhus.nimbus.world.ai.model.AiModelService;
import de.mhus.nimbus.world.shared.world.SAsset;
import de.mhus.nimbus.world.shared.world.TextureLibraryService;
import de.mhus.nimbus.world.shared.world.TextureLibraryService.Origin;
import jakarta.annotation.PostConstruct;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import javax.imageio.ImageIO;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Generates block textures for which there is no free one. */
@Service
@RequiredArgsConstructor
public class TextureGeneratorService {

    private static final String STYLE =
            " Pixel art block texture for a voxel game, exactly %1$d by %1$d large flat square pixels filling the whole"
                    + " image, no anti-aliasing, no gradients, muted natural palette of at most 12 colors, soft light from"
                    + " the top left. Straight front view of one flat face, no perspective, no 3D cube, no text, no frame.";
    private static final String TILE = " Seamless in all directions, even brightness, no single eye-catching spot.";
    private static final String CUT_OUT =
            " A single object, centered horizontally and standing on the lower edge, on a transparent background.";

    private final AiModelService modelService;
    private final TextureLibraryService textureService;
    private final SSettingsService settingsService;

    private SettingString defaultModel;

    /**
     * @param prompt      what the texture shows, the style is added
     * @param model       provider:model, null for the default
     * @param transparent an object on a transparent background instead of a tile
     * @param size        edge length in pixels
     */
    @Builder
    public record Request(String path, String prompt, String model, boolean transparent, int size, boolean overwrite) {}

    @PostConstruct
    private void init() {
        defaultModel = settingsService.getString("texture.image.ai-model", "openrouter:openai/gpt-image-2.6-flare");
    }

    public SAsset generate(WorldId collection, Request request, String createdBy) {
        if (!request.overwrite()
                && textureService.findImage(collection, request.path()).isPresent()) {
            // Checked before an image is paid for
            throw new IllegalArgumentException("Texture exists already: " + request.path());
        }
        String modelName = StringUtils.defaultIfBlank(request.model(), defaultModel.get());
        AiImageModel model = modelService
                .createImageModel(
                        modelName,
                        AiImageOptions.builder()
                                .transparentBackground(request.transparent())
                                .build())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Image model is not available: " + modelName + ". Is its API key set?"));
        String prompt = request.prompt() + STYLE.formatted(request.size()) + (request.transparent() ? CUT_OUT : TILE);
        try {
            AiImage generated = model.generate(prompt);
            BufferedImage image =
                    generated.hasBytes() ? ImageIO.read(new ByteArrayInputStream(generated.getBytes())) : null;
            if (image == null) {
                throw new IllegalStateException(modelName + " returned no readable image");
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(PixelArt.reduce(image, request.size()), "png", png);
            return textureService.store(
                    collection,
                    request.path(),
                    png.toByteArray(),
                    new Origin("AI generated", modelName, "CC0"),
                    Map.of("prompt", prompt),
                    request.overwrite(),
                    createdBy);
        } catch (AiImageException | IOException e) {
            throw new IllegalStateException(modelName + " failed: " + e.getMessage(), e);
        }
    }
}
