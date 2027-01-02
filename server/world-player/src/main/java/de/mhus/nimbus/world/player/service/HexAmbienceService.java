package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.HexAudio;
import de.mhus.nimbus.world.shared.world.HexChangedMessage;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.RunningWeatherService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Shows title, weather and background sound of a hex to the players that enter it. */
@Service
@Slf4j
public class HexAmbienceService {

    /** Client command for the background sound, an empty path stops it. */
    private static final String AUDIO_COMMAND = "hexAmbientAudio";

    private static final int NOTIFICATION_OVERLAY_BIG = 20;

    private final HexSettingsService settingsService;
    private final RunningWeatherService runningWeatherService;
    private final PlayerWeatherService playerWeatherService;
    private final ClientService clientService;
    private final WorldRedisMessagingService redisMessaging;
    private final SessionManager sessionManager;
    private final ObjectMapper objectMapper;

    public HexAmbienceService(
            HexSettingsService settingsService,
            RunningWeatherService runningWeatherService,
            PlayerWeatherService playerWeatherService,
            ClientService clientService,
            WorldRedisMessagingService redisMessaging,
            @Lazy SessionManager sessionManager,
            ObjectMapper objectMapper) {
        this.settingsService = settingsService;
        this.runningWeatherService = runningWeatherService;
        this.playerWeatherService = playerWeatherService;
        this.clientService = clientService;
        this.redisMessaging = redisMessaging;
        this.sessionManager = sessionManager;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void subscribe() {
        redisMessaging.subscribeToAllWorlds(HexChangedMessage.CHANNEL, this::handleHexChanged);
    }

    /** Called once a second. Editors work without weather and sound. */
    public void checkHex(PlayerSession session) {
        Vector3 position = session.getLastPosition();
        if (position == null
                || session.getWorldId() == null
                || session.getHexGridSize() <= 0
                || session.isEditActor()) {
            return;
        }
        HexVector2 hex = HexMathUtil.flatToHex(
                TypeUtil.vector2int((int) Math.floor(position.getX()), (int) Math.floor(position.getZ())),
                session.getHexGridSize());
        HexVector2 previous = session.getCurrentHex();
        if (hex.equals(previous)) {
            return;
        }
        // Set first: from now on the session gets the changes of the weather in this hex
        session.setCurrentHex(hex);

        Optional<WHexGrid> settings = findHex(session, hex);
        showTitle(session, settings);
        playAudio(session, settings);
        startWeather(session, settings, previous);
    }

    private void showTitle(PlayerSession session, Optional<WHexGrid> hex) {
        String title = hex.flatMap(settingsService::findTitle).orElse(null);
        // A place can reach over several hexes
        if (title != null && !title.equals(session.getHexTitle())) {
            clientService.sendCommand(
                    session, "notification", List.of(String.valueOf(NOTIFICATION_OVERLAY_BIG), "null", title));
        }
        session.setHexTitle(title);
    }

    private void playAudio(PlayerSession session, Optional<WHexGrid> hex) {
        String path = hex.flatMap(found -> settingsService.findAudio(found, session.getEpoch()))
                .map(HexAudio::clientPath)
                .orElse("");
        if (!path.equals(Objects.requireNonNullElse(session.getHexAudio(), ""))) {
            clientService.sendCommand(session, AUDIO_COMMAND, List.of(path));
        }
        session.setHexAudio(path);
    }

    private void startWeather(PlayerSession session, Optional<WHexGrid> hex, HexVector2 previous) {
        Optional<List<String>> running =
                runningWeatherService.find(session.getWorldId().getFullId(), session.getCurrentHex());
        if (running.isPresent()) {
            playerWeatherService.startWeather(session, running.get());
        } else if (!hasWeather(session, hex) && broughtWeather(session, previous)) {
            // Otherwise the rain would follow the player
            playerWeatherService.startWeather(session, List.of(RunningWeatherService.CLEAR));
        }
    }

    /** @param previous null if the player was nowhere or if the epoch is another one now, there it is the same hex */
    private boolean broughtWeather(PlayerSession session, HexVector2 previous) {
        return previous == null
                ? session.getWeather() != null && !RunningWeatherService.CLEAR.equals(session.getWeather())
                : hasWeather(session, findHex(session, previous));
    }

    private boolean hasWeather(PlayerSession session, Optional<WHexGrid> hex) {
        return hex.flatMap(found -> settingsService.findWeather(found, session.getEpoch()))
                .isPresent();
    }

    private Optional<WHexGrid> findHex(PlayerSession session, HexVector2 hex) {
        return settingsService.findHex(session.getWorldId().getId(), hex, session.getEpoch());
    }

    /** The weather is changed by the simulation, title and sound here. */
    private void handleHexChanged(String topic, String message) {
        HexChangedMessage changed = objectMapper.readValue(message, HexChangedMessage.class);
        if (changed.setting() == HexChangedMessage.Setting.WEATHER) {
            return;
        }
        String worldId = topic.substring("world:".length(), topic.lastIndexOf(":" + HexChangedMessage.CHANNEL));
        HexVector2 hex = TypeUtil.hexVector2(changed.q(), changed.r());
        for (PlayerSession session : sessionManager.getAllSessions().values()) {
            if (session.isAuthenticated()
                    && hex.equals(session.getCurrentHex())
                    && session.getWorldId().matchesFullWorld(worldId)) {
                Optional<WHexGrid> settings = findHex(session, hex);
                if (changed.setting() == HexChangedMessage.Setting.TITLE) {
                    showTitle(session, settings);
                } else {
                    playAudio(session, settings);
                }
            }
        }
    }
}
