package de.mhus.nimbus.world.ai.image.openrouter;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.mhus.nimbus.world.ai.image.AiImage;
import de.mhus.nimbus.world.ai.image.AiImageException;
import de.mhus.nimbus.world.ai.image.AiImageModel;
import de.mhus.nimbus.world.ai.image.AiImageOptions;
import de.mhus.nimbus.world.ai.model.SimpleRateLimiter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Generates images with the image endpoint of openrouter.ai. The models have different sets
 * of sizes, so only a square aspect ratio is requested and the size may differ.
 */
@RequiredArgsConstructor
class OpenRouterImageModelImpl implements AiImageModel {

    private static final int MAX_ERROR_LENGTH = 300;

    private final String name;
    private final String modelName;
    private final URI endpoint;
    private final String apiKey;
    private final AiImageOptions options;
    private final ObjectMapper objectMapper;
    private final SimpleRateLimiter rateLimiter;

    private final HttpClient httpClient =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record ImageRequest(
            String model,
            String prompt,
            @JsonProperty("aspect_ratio") String aspectRatio,
            String background,
            @JsonProperty("output_format") String outputFormat) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ImageResponse(List<ImageData> data) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ImageData(
            @JsonProperty("b64_json") String base64,
            @JsonProperty("media_type") String mediaType) {}

    @Override
    public String getName() {
        return name;
    }

    @Override
    public boolean isAvailable() {
        return StringUtils.isNotBlank(apiKey);
    }

    @Override
    public AiImage generate(String prompt) throws AiImageException {
        return generate(prompt, options.getWidth(), options.getHeight());
    }

    @Override
    public AiImage generate(String prompt, int width, int height) throws AiImageException {
        if (StringUtils.isBlank(prompt)) {
            throw new AiImageException("Prompt cannot be empty");
        }
        ImageRequest request = new ImageRequest(
                modelName,
                prompt,
                width == height ? "1:1" : null,
                options.isTransparentBackground() ? "transparent" : null,
                options.isTransparentBackground() ? "png" : null);
        try {
            rateLimiter.waitIfNeeded();
            HttpResponse<String> response = httpClient.send(
                    HttpRequest.newBuilder(endpoint)
                            .timeout(Duration.ofSeconds(options.getTimeoutSeconds()))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer " + apiKey)
                            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(request)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            rateLimiter.recordRequest();
            if (response.statusCode() != 200) {
                throw new AiImageException("OpenRouter HTTP " + response.statusCode() + ": "
                        + StringUtils.abbreviate(response.body(), MAX_ERROR_LENGTH));
            }
            return toImage(objectMapper.readValue(response.body(), ImageResponse.class));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiImageException("Image generation interrupted", e);
        } catch (IOException | JacksonException | IllegalArgumentException e) {
            throw new AiImageException("OpenRouter image generation failed: " + e.getMessage(), e);
        }
    }

    private static AiImage toImage(ImageResponse response) throws AiImageException, IOException {
        ImageData data = response.data() == null || response.data().isEmpty()
                ? null
                : response.data().getFirst();
        if (data == null || StringUtils.isBlank(data.base64())) {
            throw new AiImageException("OpenRouter returned no image");
        }
        byte[] bytes = Base64.getDecoder().decode(data.base64());
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        AiImage.AiImageBuilder result =
                AiImage.builder().bytes(bytes).mimeType(StringUtils.defaultIfBlank(data.mediaType(), "image/png"));
        return image == null
                ? result.build()
                : result.width(image.getWidth()).height(image.getHeight()).build();
    }
}
