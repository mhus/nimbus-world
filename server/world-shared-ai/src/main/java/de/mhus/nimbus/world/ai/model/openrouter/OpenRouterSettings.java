package de.mhus.nimbus.world.ai.model.openrouter;

import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.shared.settings.SettingInteger;
import de.mhus.nimbus.shared.settings.SettingPassword;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Configuration for models that are reached through openrouter.ai. */
@Component
@RequiredArgsConstructor
public class OpenRouterSettings {

    private final SSettingsService settingsService;

    /** Used if no key is set in the settings, e.g. in a local development environment. */
    @Value("${nimbus.ai.openrouter.api-key:${OPENROUTER_API_KEY:}}")
    private String environmentApiKey;

    private SettingPassword apiKey;
    private SettingInteger imageRateLimit;

    @PostConstruct
    private void init() {
        apiKey = settingsService.getPassword("openrouter.apiKey");
        imageRateLimit = settingsService.getInteger("openrouter.image.rateLimit", 20);
    }

    public String getApiKey() {
        return StringUtils.firstNonBlank(apiKey.get(), environmentApiKey);
    }

    /** Image requests per minute. */
    public int getImageRateLimit() {
        return imageRateLimit.get();
    }

    public boolean isAvailable() {
        return StringUtils.isNotBlank(getApiKey());
    }
}
