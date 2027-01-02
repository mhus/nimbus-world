package de.mhus.nimbus.world.control.config;

import java.util.regex.Pattern;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;
import tools.jackson.dataformat.yaml.util.StringQuotingChecker;

/**
 * Configuration for YAML serialization used in import/export.
 * Creates a deterministic, diff-friendly YAML mapper.
 */
@Configuration
public class YamlMapperConfig {

    /**
     * Creates a YAMLMapper configured for deterministic output.
     * - Java 8 Time support (built-in in Jackson 3)
     * - Dates as ISO-8601 strings (not timestamps)
     * - Map entries sorted by keys (for consistent diffs)
     * - No document start marker (---)
     * - Minimal quotes (cleaner output), but texts which look like a number are quoted to stay texts
     * - Array indents with indicators (better readability)
     */
    @Bean("syncYamlMapper")
    public YAMLMapper syncYamlMapper() {
        // Jackson 3: mapper is immutable, configure through the builder.
        // java.time support (jsr310) is built-in and registered automatically.
        return YAMLMapper.builder(YAMLFactory.builder()
                        .stringQuotingChecker(new NumberQuotingChecker())
                        // The default is 3 MB, the files of large models have more than 10 MB
                        .loadSettings(LoadSettings.builder()
                                .setCodePointLimit(Integer.MAX_VALUE)
                                .build())
                        .build())
                .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, false)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .configure(YAMLWriteFeature.WRITE_DOC_START_MARKER, false)
                .configure(YAMLWriteFeature.MINIMIZE_QUOTES, true)
                .configure(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS, true)
                .configure(YAMLWriteFeature.INDENT_ARRAYS_WITH_INDICATOR, true)
                .build();
    }

    /** Also quotes the less common notations of numbers, e.g. 1_000, 1e5, 0x1F or +7. */
    private static final class NumberQuotingChecker extends StringQuotingChecker.Default {

        private static final long serialVersionUID = 1L;

        private static final Pattern NUMBER = Pattern.compile(
                "[-+]?[0-9._]+([eE][-+]?[0-9]+)?|[-+]?0[xob][0-9a-fA-F_]+|[-+]?\\.(inf|nan)", Pattern.CASE_INSENSITIVE);

        @Override
        public boolean needToQuoteValue(String value) {
            return super.needToQuoteValue(value) || NUMBER.matcher(value).matches();
        }
    }
}
