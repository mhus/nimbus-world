package de.mhus.nimbus.world.ai.image.openrouter;

import de.mhus.nimbus.world.ai.image.AiImageModel;
import de.mhus.nimbus.world.ai.image.AiImageOptions;
import de.mhus.nimbus.world.ai.image.LangchainImageModel;
import de.mhus.nimbus.world.ai.model.SimpleRateLimiter;
import de.mhus.nimbus.world.ai.model.openrouter.OpenRouterSettings;
import java.net.URI;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Image models of openrouter.ai, addressed as {@code openrouter:<vendor>/<model>}, e.g.
 * {@code openrouter:openai/gpt-image-2.6-flare}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OpenRouterImageModelProvider implements LangchainImageModel {

    private static final String PROVIDER_NAME = "openrouter";
    private static final URI ENDPOINT = URI.create("https://openrouter.ai/api/v1/images");

    private final OpenRouterSettings settings;
    private final ObjectMapper objectMapper;

    private SimpleRateLimiter rateLimiter;

    @Override
    public String getName() {
        return PROVIDER_NAME;
    }

    @Override
    public Optional<AiImageModel> createImageModel(String modelName, AiImageOptions options) {
        if (!isAvailable()) {
            log.warn("OpenRouter API key not configured");
            return Optional.empty();
        }
        return Optional.of(new OpenRouterImageModelImpl(
                PROVIDER_NAME + ":" + modelName,
                modelName,
                ENDPOINT,
                settings.getApiKey(),
                options,
                objectMapper,
                sharedRateLimiter()));
    }

    @Override
    public boolean isAvailable() {
        return settings.isAvailable();
    }

    private synchronized SimpleRateLimiter sharedRateLimiter() {
        if (rateLimiter == null) {
            rateLimiter = new SimpleRateLimiter(settings.getImageRateLimit());
        }
        return rateLimiter;
    }
}
