package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * What a player notices when entering a hex: title, weather and background sound. Weather and sound are JSON in the
 * parameters of the hex. A value for an epoch counts for the epochs that descend from it as well.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HexSettingsService {

    private static final String WEATHER = "w_";
    private static final String AUDIO = "a_";

    /** The generator names a hex like its feature with the position, e.g. 'coast-ring-0 [0;4]'. */
    private static final Pattern GENERATED_TITLE = Pattern.compile(".*\\[-?\\d+;-?\\d+]\\s*");

    private final WHexGridService hexGridService;
    private final WWorldService worldService;
    private final WorldRedisMessagingService messagingService;
    private final ObjectMapper objectMapper;

    /** Variant of the hex in an epoch. A hex without epochs counts for all of them. */
    public Optional<WHexGrid> findHex(String worldId, HexVector2 position, int epoch) {
        return hexGridService.findAllByWorldIdAndPosition(worldId, position).stream()
                .filter(hex -> hex.existsInEpoch(epoch))
                .findFirst();
    }

    /** Let the hex go on separately from an epoch on, see {@link WHexGridService#detach}. */
    public WHexGrid detach(String worldId, HexVector2 position, int epoch) {
        return hexGridService.detach(worldId, position, epoch);
    }

    /** Title for players, empty if there is only the technical one of the generator. */
    public Optional<String> findTitle(WHexGrid hex) {
        return Optional.ofNullable(hex.getPublicData().getTitle())
                .filter(StringUtils::isNotBlank)
                .filter(title -> !GENERATED_TITLE.matcher(title).matches());
    }

    public Optional<HexWeather> findWeather(WHexGrid hex, int epoch) {
        return find(hex, WEATHER, epoch, HexWeather.class);
    }

    public Optional<HexAudio> findAudio(WHexGrid hex, int epoch) {
        return find(hex, AUDIO, epoch, HexAudio.class);
    }

    /** @param description null to keep it */
    public WHexGrid setTitle(WHexGrid hex, String title, String description) {
        return update(hex, HexChangedMessage.Setting.TITLE, entity -> {
            entity.getPublicData().setTitle(title);
            if (description != null) {
                entity.getPublicData().setDescription(description);
            }
        });
    }

    /** @param weather null to remove the weather of this epoch */
    public WHexGrid setWeather(WHexGrid hex, int epoch, HexWeather weather) {
        return update(hex, HexChangedMessage.Setting.WEATHER, entity -> put(entity, WEATHER + epoch, weather));
    }

    /** @param audio null to remove the sound of this epoch */
    public WHexGrid setAudio(WHexGrid hex, int epoch, HexAudio audio) {
        return update(hex, HexChangedMessage.Setting.AUDIO, entity -> put(entity, AUDIO + epoch, audio));
    }

    /** Change the running weather. It is not stored, the simulation goes on afterwards. */
    public void startWeather(String worldId, HexWeatherNowMessage message) {
        messagingService.publish(worldId, HexWeatherNowMessage.CHANNEL, objectMapper.writeValueAsString(message));
    }

    private <T> Optional<T> find(WHexGrid hex, String prefix, int epoch, Class<T> type) {
        Map<String, String> parameters = hex.getParameters();
        if (parameters == null || parameters.keySet().stream().noneMatch(key -> key.startsWith(prefix))) {
            return Optional.empty();
        }
        Stream<String> epochs = Stream.concat(
                Stream.of(String.valueOf(epoch)),
                worldService.getEpochOrder(hex.getWorldId(), epoch).stream()
                        .map(meta -> String.valueOf(meta.getEpoch())));
        return Stream.concat(epochs, Stream.of(""))
                .map(suffix -> parameters.get(prefix + suffix))
                .filter(StringUtils::isNotBlank)
                .findFirst()
                .flatMap(json -> read(hex, json, type));
    }

    private <T> Optional<T> read(WHexGrid hex, String json, Class<T> type) {
        try {
            return Optional.of(objectMapper.readValue(json, type));
        } catch (JacksonException e) {
            log.warn(
                    "Hex {} of world {} has an invalid {}: {}",
                    hex.getPosition(),
                    hex.getWorldId(),
                    type.getSimpleName(),
                    e.getOriginalMessage());
            return Optional.empty();
        }
    }

    private void put(WHexGrid hex, String key, Object value) {
        Map<String, String> parameters =
                hex.getParameters() == null ? new HashMap<>() : new HashMap<>(hex.getParameters());
        if (value == null) {
            parameters.remove(key);
        } else {
            parameters.put(key, objectMapper.writeValueAsString(value));
        }
        hex.setParameters(parameters);
    }

    private WHexGrid update(WHexGrid hex, HexChangedMessage.Setting setting, Consumer<WHexGrid> change) {
        WHexGrid updated = hexGridService
                .updateById(hex.getId(), change)
                .orElseThrow(() -> new IllegalArgumentException("Hex not found: " + hex.getPosition()));
        HexVector2 position = updated.getPublicData().getPosition();
        messagingService.publish(
                updated.getWorldId(),
                HexChangedMessage.CHANNEL,
                objectMapper.writeValueAsString(new HexChangedMessage(position.getQ(), position.getR(), setting)));
        return updated;
    }
}
