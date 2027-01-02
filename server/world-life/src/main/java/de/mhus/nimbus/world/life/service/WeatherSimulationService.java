package de.mhus.nimbus.world.life.service;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.life.model.ChunkCoordinate;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.EpochSwitchMessage;
import de.mhus.nimbus.world.shared.world.HexChangedMessage;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.HexWeather;
import de.mhus.nimbus.world.shared.world.HexWeatherNowMessage;
import de.mhus.nimbus.world.shared.world.RunningWeatherService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import de.mhus.nimbus.world.shared.world.WorldTimeService;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Weather simulation service for active hex grid regions.
 *
 * Runs as a scheduled service parallel to SimulatorService.
 * Tracks active hex grids (derived from active chunks) and simulates weather
 * phases based on the weather of the hex, see {@link HexSettingsService}.
 *
 * Weather commands are broadcast to clients via SessionCommandService.sendToHexGrid(). The running weather is
 * kept in the {@link RunningWeatherService}, players that enter the hex later get it from there.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WeatherSimulationService implements MultiWorldChunkService.WorldChunkChangeListener {

    /** The running weather stays known a bit longer than its phase, until the simulation has started the next one. */
    private static final int PHASE_GAP_SECONDS = 60;

    private final MultiWorldChunkService multiWorldChunkService;
    private final SessionCommandService sessionCommandService;
    private final HexSettingsService hexSettingsService;
    private final RunningWeatherService runningWeatherService;
    private final WWorldService worldService;
    private final WWorldInstanceService worldInstanceService;
    private final WorldTimeService worldTimeService;
    private final WorldRedisMessagingService redisMessaging;
    private final ObjectMapper objectMapper;

    /**
     * Weather state per hex grid per world.
     * Key: full worldId -> "q;r" -> HexWeatherState
     */
    private final Map<String, Map<String, HexWeatherState>> worldWeatherStates = new ConcurrentHashMap<>();

    /**
     * Cached world data.
     */
    private final Map<String, WWorld> worldCache = new ConcurrentHashMap<>();

    private final Map<String, Integer> epochCache = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        multiWorldChunkService.addWorldChunkChangeListener(this);
        redisMessaging.subscribeToAllWorlds(HexChangedMessage.CHANNEL, this::handleHexChanged);
        redisMessaging.subscribeToAllWorlds(HexWeatherNowMessage.CHANNEL, this::handleWeatherNow);
        redisMessaging.subscribeToAllWorlds(EpochSwitchMessage.CHANNEL, this::handleEpochSwitch);
        log.info("WeatherSimulationService initialized");
    }

    @Override
    public void onChunksActivated(WorldId worldId, Set<ChunkCoordinate> added) {
        String wid = worldId.getFullId();
        Map<String, HexWeatherState> hexStates =
                worldWeatherStates.computeIfAbsent(wid, k -> new ConcurrentHashMap<>());
        for (HexVector2 hex : findHexes(wid, added)) {
            if (!hexStates.containsKey(TypeUtil.toStringHexCoord(hex))) {
                initializeHexWeather(wid, hex, hexStates);
            }
        }
    }

    @Override
    public void onChunksDeactivated(WorldId worldId, Set<ChunkCoordinate> removed) {
        // We keep weather states alive even when chunks deactivate
        // They will be cleaned up when no chunks reference them anymore
        // This avoids weather restart flicker when players move between chunks
    }

    /**
     * Main weather simulation loop. Runs every 5 seconds.
     */
    @Scheduled(fixedDelayString = "#{${world.life.weather-interval-ms:5000}}")
    public void weatherSimulationLoop() {
        long currentTime = System.currentTimeMillis();

        for (Map.Entry<String, Map<String, HexWeatherState>> worldEntry : worldWeatherStates.entrySet()) {
            String worldId = worldEntry.getKey();
            Map<String, HexWeatherState> hexStates = worldEntry.getValue();

            // Check if world still has active chunks
            WorldId wid = WorldId.of(worldId).orElse(null);
            if (wid == null) continue;
            if (multiWorldChunkService.getActiveChunks(wid).isEmpty()) {
                forgetWorld(worldId, hexStates);
                continue;
            }

            for (HexWeatherState state : hexStates.values()) {
                try {
                    simulateHexWeather(worldId, state, currentTime);
                } catch (Exception e) {
                    log.error(
                            "Error simulating weather for hex {} in world {}: {}",
                            state.hex,
                            worldId,
                            e.getMessage(),
                            e);
                }
            }
        }
    }

    /** Without active chunks there is no weather. World and epoch are read again when players come back. */
    private void forgetWorld(String worldId, Map<String, HexWeatherState> hexStates) {
        if (!hexStates.isEmpty()) {
            log.debug("No active chunks for world {}, clearing {} weather states", worldId, hexStates.size());
            hexStates.values().forEach(state -> runningWeatherService.remove(worldId, state.hex));
            hexStates.clear();
        }
        worldCache.remove(worldId);
        epochCache.remove(worldId);
    }

    private void handleHexChanged(String topic, String message) {
        HexChangedMessage changed = objectMapper.readValue(message, HexChangedMessage.class);
        if (changed.setting() == HexChangedMessage.Setting.WEATHER) {
            findActiveWorlds(topic, HexChangedMessage.CHANNEL)
                    .forEach(worldId -> reloadWeather(worldId, TypeUtil.hexVector2(changed.q(), changed.r())));
        }
    }

    /** Another epoch can have another weather in every hex. */
    private void handleEpochSwitch(String topic, String message) {
        EpochSwitchMessage epochSwitch = objectMapper.readValue(message, EpochSwitchMessage.class);
        worldWeatherStates.keySet().stream()
                .map(WorldId::unchecked)
                .filter(epochSwitch::concerns)
                .forEach(world -> {
                    String worldId = world.getFullId();
                    epochCache.put(worldId, epochSwitch.epoch());
                    Set<HexVector2> hexes = findHexes(worldId, multiWorldChunkService.getActiveChunks(world));
                    // Also those without players, they would keep the old weather
                    worldWeatherStates.get(worldId).values().forEach(state -> hexes.add(state.hex));
                    hexes.forEach(hex -> reloadWeather(worldId, hex));
                });
    }

    private void handleWeatherNow(String topic, String message) {
        HexWeatherNowMessage now = objectMapper.readValue(message, HexWeatherNowMessage.class);
        findActiveWorlds(topic, HexWeatherNowMessage.CHANNEL).forEach(worldId -> {
            HexVector2 hex = TypeUtil.hexVector2(now.q(), now.r());
            HexWeatherState state = worldWeatherStates.get(worldId).get(TypeUtil.toStringHexCoord(hex));
            if (state != null) {
                startScenario(worldId, state, now.scenario(), now.durationSeconds(), System.currentTimeMillis());
            }
        });
    }

    /** The world of the topic and all of its instances that are simulated here. */
    private List<String> findActiveWorlds(String topic, String channel) {
        String changedWorld = topic.substring("world:".length(), topic.lastIndexOf(":" + channel));
        return worldWeatherStates.keySet().stream()
                .filter(worldId -> WorldId.of(worldId)
                        .filter(id -> id.matchesFullWorld(changedWorld))
                        .isPresent())
                .toList();
    }

    private void reloadWeather(String worldId, HexVector2 hex) {
        Set<ChunkCoordinate> activeChunks =
                WorldId.of(worldId).map(multiWorldChunkService::getActiveChunks).orElse(Set.of());
        // Without players it is read again when somebody comes
        boolean active = findHexes(worldId, activeChunks).contains(hex);
        Map<String, HexWeatherState> hexStates = worldWeatherStates.get(worldId);
        boolean hadWeather = hexStates.remove(TypeUtil.toStringHexCoord(hex)) != null;
        if (!(active && initializeHexWeather(worldId, hex, hexStates)) && hadWeather) {
            runningWeatherService.remove(worldId, hex);
            sessionCommandService.sendToHexGrid(
                    worldId,
                    hex.getQ(),
                    hex.getR(),
                    RunningWeatherService.COMMAND,
                    List.of(RunningWeatherService.CLEAR));
        }
    }

    private Set<HexVector2> findHexes(String worldId, Set<ChunkCoordinate> chunks) {
        WWorld world = getCachedWorld(worldId);
        int hexGridSize = world == null || world.getPublicData() == null
                ? 0
                : world.getPublicData().getHexGridSize();
        if (hexGridSize <= 0) {
            return new LinkedHashSet<>();
        }
        int chunkSize = world.getPublicData().getChunkSize();
        Set<HexVector2> hexes = new LinkedHashSet<>();
        for (ChunkCoordinate chunk : chunks) {
            hexes.addAll(
                    Arrays.asList(HexMathUtil.getHexesForChunk(hexGridSize, chunkSize, chunk.getCx(), chunk.getCz())));
        }
        return hexes;
    }

    /** @return false if the hex has no weather */
    private boolean initializeHexWeather(String worldId, HexVector2 hex, Map<String, HexWeatherState> hexStates) {
        int epoch = getCachedEpoch(worldId);
        Optional<HexWeather> weather;
        try {
            weather = hexSettingsService
                    .findHex(worldId, hex, epoch)
                    .flatMap(found -> hexSettingsService.findWeather(found, epoch));
        } catch (Exception e) {
            log.error("Failed to initialize weather for hex {} in world {}: {}", hex, worldId, e.getMessage(), e);
            return false;
        }
        weather.ifPresent(found -> {
            hexStates.put(TypeUtil.toStringHexCoord(hex), new HexWeatherState(hex, found));
            log.info(
                    "Initialized weather for hex {} in world {}: base={}, permanent={}",
                    hex,
                    worldId,
                    found.base(),
                    found.permanent());
        });
        return weather.isPresent();
    }

    private void simulateHexWeather(String worldId, HexWeatherState state, long currentTime) {
        // Check if current phase has ended
        if (currentTime < state.phaseEndTime) return;

        if (state.weather.permanent()) {
            startScenario(worldId, state, state.weather.base(), HexWeather.MAX_DURATION, currentTime);
        } else {
            String next = selectNextScenario(worldId, state);
            startScenario(worldId, state, next, selectDuration(state.weather, next), currentTime);
        }
    }

    private void startScenario(
            String worldId, HexWeatherState state, String scenario, int durationSeconds, long currentTime) {
        state.currentScenario = scenario;
        state.phaseEndTime = currentTime + (durationSeconds * 1000L);

        // Build command args: startWeather("rain", "intensity", "70", ...)
        List<String> args = new ArrayList<>();
        args.add(scenario);
        resolveParams(state.weather, scenario).forEach((name, value) -> {
            args.add(name);
            args.add(value);
        });

        runningWeatherService.put(
                worldId, state.hex, args, Duration.ofSeconds((long) durationSeconds + PHASE_GAP_SECONDS));
        sessionCommandService.sendToHexGrid(
                worldId, state.hex.getQ(), state.hex.getR(), RunningWeatherService.COMMAND, args);

        log.info("Weather change in world {} hex {}: {} for {}s", worldId, state.hex, args, durationSeconds);
    }

    /**
     * Select the next weather scenario using weighted random selection.
     * Considers: allowed transitions (next), base weight, season/daytime modifiers.
     */
    private String selectNextScenario(String worldId, HexWeatherState state) {
        HexWeather weather = state.weather;
        Set<String> candidates = new LinkedHashSet<>();
        HexWeather.Scenario current = weather.scenarios().get(state.currentScenario);
        if (current != null) {
            candidates.addAll(current.next());
        }
        candidates.add(weather.base());
        candidates.retainAll(weather.scenarios().keySet());

        Map<String, Double> seasonModifier = weather.seasonModifier().getOrDefault(getCurrentSeason(worldId), Map.of());
        Map<String, Double> daytimeModifier =
                weather.daytimeModifier().getOrDefault(getCurrentDaytime(worldId), Map.of());

        Map<String, Double> weights = new LinkedHashMap<>();
        for (String candidate : candidates) {
            double weight = weather.scenarios().get(candidate).weight()
                    + seasonModifier.getOrDefault(candidate, 0.0)
                    + daytimeModifier.getOrDefault(candidate, 0.0)
                    + (candidate.equals(weather.base()) ? weather.baseWeight() : 0);
            weights.put(candidate, Math.max(0, weight));
        }

        // Weighted random selection
        double totalWeight =
                weights.values().stream().mapToDouble(Double::doubleValue).sum();
        if (totalWeight <= 0) {
            return weather.base();
        }

        double random = ThreadLocalRandom.current().nextDouble() * totalWeight;
        double cumulative = 0;
        for (Map.Entry<String, Double> entry : weights.entrySet()) {
            cumulative += entry.getValue();
            if (random < cumulative) {
                return entry.getKey();
            }
        }

        return weather.base();
    }

    /**
     * Select a random duration within the scenario's [min, max] range.
     */
    private int selectDuration(HexWeather weather, String name) {
        HexWeather.Scenario scenario = weather.scenarios().get(name);
        return scenario == null
                ? HexWeather.MIN_DURATION
                : ThreadLocalRandom.current().nextInt(scenario.minDuration(), scenario.maxDuration() + 1);
    }

    /**
     * Resolve random parameter values from the scenario's params definition.
     */
    private Map<String, String> resolveParams(HexWeather weather, String name) {
        Map<String, String> result = new LinkedHashMap<>();
        HexWeather.Scenario scenario = weather.scenarios().get(name);
        if (scenario != null) {
            scenario.params().forEach((param, range) -> {
                double value = range.min() + ThreadLocalRandom.current().nextDouble() * (range.max() - range.min());
                result.put(
                        param,
                        range.whole() ? String.valueOf(Math.round(value)) : String.format(Locale.ROOT, "%.2f", value));
            });
        }
        return result;
    }

    private String getCurrentSeason(String worldId) {
        WWorld world = getCachedWorld(worldId);
        if (world == null || world.getPublicData() == null) return "summer";
        return worldTimeService.getCurrentSeason(world.getPublicData());
    }

    private String getCurrentDaytime(String worldId) {
        WWorld world = getCachedWorld(worldId);
        if (world == null || world.getPublicData() == null) return "day";
        return worldTimeService.getCurrentDaySection(world.getPublicData());
    }

    private WWorld getCachedWorld(String worldId) {
        return worldCache.computeIfAbsent(worldId, id -> {
            WorldId wid = WorldId.of(id).orElse(null);
            return wid != null ? worldService.getByWorldId(wid).orElse(null) : null;
        });
    }

    private int getCachedEpoch(String worldId) {
        return epochCache.computeIfAbsent(worldId, id -> {
            WorldId wid = WorldId.of(id).orElse(null);
            if (wid != null && wid.isInstance()) {
                return worldInstanceService
                        .findByInstanceIdWithValidation(wid.getId())
                        .map(instance -> instance.getEpoch())
                        .orElse(0);
            }
            return 0;
        });
    }

    /**
     * Internal state for weather simulation of a single hex grid.
     */
    private static class HexWeatherState {
        private final HexVector2 hex;
        private final HexWeather weather;
        private volatile String currentScenario;
        // The first weather starts at once
        private volatile long phaseEndTime;

        HexWeatherState(HexVector2 hex, HexWeather weather) {
            this.hex = hex;
            this.weather = weather;
            this.currentScenario = weather.base();
        }
    }
}
