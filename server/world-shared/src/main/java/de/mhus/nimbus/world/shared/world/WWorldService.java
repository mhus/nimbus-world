package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.service.SSettingsService;
import de.mhus.nimbus.shared.settings.SettingString;
import de.mhus.nimbus.shared.types.UserId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.user.ActorRoles;
import de.mhus.nimbus.world.shared.access.EditorWorldAccessService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class WWorldService {

    private final WWorldRepository repository;
    private final WWorldCollectionRepository worldCollectionRepository;
    private final WWorldInstanceService instanceService;
    private final SSettingsService settingsService;

    @Autowired
    @Lazy
    private EditorWorldAccessService editorWorldAccessService;

    private SettingString adminUsername;

    private String getAdminUsername() {
        if (adminUsername == null) {
            adminUsername = settingsService.getString("control.admin.create.username", "mhus");
        }
        return adminUsername.get();
    }

    @Transactional(readOnly = true)
    public Optional<WWorld> getByWorldId(WorldId worldId) {
        return getByWorldId(worldId.getId());
    }

    @Transactional(readOnly = true)
    public Optional<WWorld> getByWorldId(String worldId) {
        if (worldId == null || worldId.isBlank()) {
            return Optional.empty();
        }

        // Parse worldId using WorldId class
        WorldId parsedWorldId = WorldId.unchecked(worldId);

        // Check if this is an instance world (format: regionId:worldName[:zone]:instance per WorldId spec)
        if (parsedWorldId.isInstance()) {
            return loadInstanceWorld(worldId);
        }

        Optional<WWorld> world = repository.findByWorldId(worldId);

        // Enrich zone worlds with main world data
        if (parsedWorldId.isZone()) {
            return world.map(w -> enrichZoneWithMainWorldData(parsedWorldId, w));
        }

        // Regular world (no zone, no instance)
        return world;
    }

    /**
     * Loads an instance world.
     * Steps:
     * 1. Check for synthetic editor instance (e- prefix)
     * 2. Validate instance exists and extract main worldId from instance
     * 3. Load main world (with zone enrichment if applicable)
     * 4. Load instance data
     * 5. Override worldId in WWorld with full instance ID
     *
     * @param fullInstanceId The full instance ID (format: regionId:worldName[:zone]:instance, e.g. "main:terra::abc" or "main:terra:zone:abc")
     * @return The enriched world with instance data
     */
    private Optional<WWorld> loadInstanceWorld(String fullInstanceId) {
        try {
            WorldId parsedId = WorldId.unchecked(fullInstanceId);

            // Check for synthetic editor instance (e-prefix, e.g. "e-0", "e-2")
            if (parsedId.isEditorInstance()) {
                return loadSyntheticEditorInstance(parsedId, fullInstanceId);
            }

            // Load and validate instance data
            Optional<WWorldInstance> instanceOpt = instanceService.findByInstanceIdWithValidation(fullInstanceId);

            if (instanceOpt.isEmpty()) {
                log.warn("Instance not found or validation failed: {}", fullInstanceId);
                return Optional.empty();
            }

            WWorldInstance instance = instanceOpt.get();
            String mainWorldId = instance.getWorldId();

            log.debug("Loading instance world: instanceId={}, mainWorldId={}", fullInstanceId, mainWorldId);

            // Load main world (this will handle zone enrichment automatically)
            // The instance belongs to the main world, but this can be the address of one of its zones
            Optional<WWorld> mainWorldOpt =
                    getByWorldId(parsedId.toBaseWorldId().getId());

            if (mainWorldOpt.isEmpty()) {
                log.warn("Main world not found for instance {}: {}", fullInstanceId, mainWorldId);
                return Optional.empty();
            }

            WWorld world = mainWorldOpt.get();

            // Override worldId in WWorld with the full instance ID
            world.setWorldId(fullInstanceId);

            log.debug(
                    "Enriched world with instance data: instanceId={}, title={}, creator={}",
                    fullInstanceId,
                    instance.getTitle(),
                    instance.getCreator());

            return Optional.of(world);

        } catch (Exception e) {
            log.error("Error loading instance world {}: {}", fullInstanceId, e.getMessage(), e);
            return Optional.empty();
        }
    }

    /**
     * @deprecated Use {@link WorldId#isEditorInstance()} instead.
     */
    @Deprecated
    public static boolean isSyntheticInstance(WorldId worldId) {
        return worldId.isEditorInstance();
    }

    /**
     * @deprecated Use {@link WorldId#getEditorEpoch()} instead.
     */
    @Deprecated
    public static int parseSyntheticEpoch(WorldId worldId) {
        return worldId.getEditorEpoch();
    }

    /**
     * Loads a synthetic editor instance.
     * No DB lookup, no COW - returns the base world with the synthetic instance worldId.
     * The epoch is extracted from the instance ID (e.g. "e-2" -> epoch 2).
     *
     * @param parsedId The parsed WorldId
     * @param fullInstanceId The full instance ID string
     * @return The base world with synthetic instance worldId
     */
    private Optional<WWorld> loadSyntheticEditorInstance(WorldId parsedId, String fullInstanceId) {
        int epoch;
        try {
            epoch = parsedId.getEditorEpoch();
        } catch (NumberFormatException e) {
            log.warn("Invalid synthetic instance epoch: {}", fullInstanceId);
            return Optional.empty();
        }

        // Load base world (no instance, no COW)
        String baseWorldId = parsedId.toBaseWorldId().getId();
        Optional<WWorld> baseWorldOpt = getByWorldId(baseWorldId);

        if (baseWorldOpt.isEmpty()) {
            log.warn("Base world not found for synthetic instance {}: {}", fullInstanceId, baseWorldId);
            return Optional.empty();
        }

        WWorld world = baseWorldOpt.get();

        // Validate epoch exists in world definition
        boolean epochValid =
                world.getEpoches() != null && world.getEpoches().stream().anyMatch(e -> e.getEpoch() == epoch);
        if (!epochValid) {
            log.warn("Epoch {} not defined in world {} for synthetic instance {}", epoch, baseWorldId, fullInstanceId);
            return Optional.empty();
        }

        // Keep base worldId (no COW) but set the synthetic instance ID for routing
        world.setWorldId(fullInstanceId);

        log.debug("Loaded synthetic editor instance: {} (epoch={}, baseWorld={})", fullInstanceId, epoch, baseWorldId);
        return Optional.of(world);
    }

    /**
     * Enriches a zone world with what it has in common with the main world: epochs, instances, time and season.
     *
     * @param zoneWorldId The parsed zone worldId
     * @param zoneWorld The loaded zone world
     * @return The zone world enriched with main world data
     */
    private WWorld enrichZoneWithMainWorldData(WorldId zoneWorldId, WWorld zoneWorld) {
        try {
            // Get main worldId (without zone and instance)
            WorldId mainWorldId = zoneWorldId.toMainWorld();

            // Load main world
            Optional<WWorld> mainWorldOpt = repository.findByWorldId(mainWorldId.getId());

            if (mainWorldOpt.isEmpty()) {
                log.warn("Main world not found for zone {}: {}", zoneWorldId.getId(), mainWorldId.getId());
                return zoneWorld;
            }

            WWorld mainWorld = mainWorldOpt.get();

            zoneWorld.setEpoches(mainWorld.getEpoches());
            zoneWorld.setInstanceType(mainWorld.getInstanceType());
            zoneWorld.setMaxPlayersPerInstance(mainWorld.getMaxPlayersPerInstance());

            // Check if both worlds have publicData
            if (zoneWorld.getPublicData() == null || mainWorld.getPublicData() == null) {
                log.warn(
                        "Cannot enrich zone world - missing publicData: zone={}, main={}",
                        zoneWorld.getPublicData() == null,
                        mainWorld.getPublicData() == null);
                return zoneWorld;
            }

            // Copy time system data from main to zone
            copyTimeSystemData(mainWorld, zoneWorld);

            log.debug("Enriched zone world {} with data from main world {}", zoneWorldId.getId(), mainWorldId.getId());

            return zoneWorld;

        } catch (Exception e) {
            log.error("Error enriching zone world {}: {}", zoneWorldId.getId(), e.getMessage(), e);
            return zoneWorld; // Return zone world as-is on error
        }
    }

    /**
     * Copies time system and season data from main world to zone world.
     * Copies:
     * - worldTime (entire time system configuration)
     * - seasonStatus
     * - seasonProgress
     *
     * @param mainWorld The main world (source)
     * @param zoneWorld The zone world (target, will be modified)
     */
    private void copyTimeSystemData(WWorld mainWorld, WWorld zoneWorld) {
        var mainPublicData = mainWorld.getPublicData();
        var zonePublicData = zoneWorld.getPublicData();

        // Copy seasonStatus (primitive byte, always copy)
        zonePublicData.setSeasonStatus(mainPublicData.getSeasonStatus());

        // Copy seasonProgress (primitive double, always copy)
        zonePublicData.setSeasonProgress(mainPublicData.getSeasonProgress());

        // Copy worldTime settings
        if (mainPublicData.getSettings() != null && mainPublicData.getSettings().getWorldTime() != null) {
            // Ensure zone has settings structure
            if (zonePublicData.getSettings() == null) {
                zonePublicData.setSettings(new de.mhus.nimbus.generated.types.WorldInfoSettingsDTO());
            }

            // Copy the entire worldTime object
            var mainWorldTime = mainPublicData.getSettings().getWorldTime();
            zonePublicData.getSettings().setWorldTime(mainWorldTime);

            log.debug(
                    "Copied time system data: seasonStatus={}, seasonProgress={}, currentEra={}",
                    mainPublicData.getSeasonStatus(),
                    mainPublicData.getSeasonProgress(),
                    mainWorldTime.getCurrentEra());
        }
    }

    /**
     * Returns synthetic editor instances for a world based on its defined epochs.
     * Each epoch produces one instance with instanceId "e-{epoch}".
     * Validates that the user has the EDITOR actor role for this world.
     *
     * @param worldId The base worldId (must be a main world)
     * @param userId The userId to check editor access for
     * @return List of synthetic WWorldInstance objects, empty if user is not an editor or world not found
     */
    @Transactional(readOnly = true)
    public List<WWorldInstance> getEditorInstances(String worldId, String username) {
        UserId userId = UserId.of(username).orElse(null);
        if (userId == null) {
            log.warn("getEditorInstances: invalid username: {}", username);
            return List.of();
        }
        Optional<WWorld> worldOpt = repository.findByWorldId(worldId);
        if (worldOpt.isEmpty()) {
            log.warn("getEditorInstances: world not found: {}", worldId);
            return List.of();
        }
        WWorld world = worldOpt.get();

        // Verify user has EDITOR role
        if (!world.getActorRolesForUser(userId).contains(ActorRoles.EDITOR)) {
            log.warn("getEditorInstances: user {} does not have EDITOR role for world {}", userId, worldId);
            return List.of();
        }

        List<WEpochMeta> epochs = world.getEpoches();
        if (epochs == null || epochs.isEmpty()) {
            log.debug("getEditorInstances: no epochs defined for world {}", worldId);
            return List.of();
        }

        List<WWorldInstance> result = new ArrayList<>();
        for (WEpochMeta epoch : epochs) {
            WWorldInstance synthetic = new WWorldInstance();
            synthetic.setInstanceId("e-" + epoch.getEpoch());
            synthetic.setWorldId(worldId);
            synthetic.setTitle("Epoch " + epoch.getEpoch() + ": " + epoch.getName());
            synthetic.setCreator("system");
            synthetic.setPlayers(List.of());
            result.add(synthetic);
        }

        log.debug("getEditorInstances: returning {} synthetic instances for world {}", result.size(), worldId);
        return result;
    }

    /**
     * Find all worlds (no filtering, no pagination).
     * WARNING: This loads ALL worlds into memory. Use searchWorlds() for large result sets.
     */
    @Transactional(readOnly = true)
    public List<WWorld> findAll() {
        return repository.findAll();
    }

    /**
     * Search worlds with datamain-level filtering and pagination.
     * Searches in worldId, name, and description fields (case-insensitive).
     *
     * @param searchQuery Optional search query (can be null/empty for no filter)
     * @param offset Pagination offset (0-maind)
     * @param limit Pagination limit
     * @return WorldSearchResult with paginated worlds and total count
     */
    @Transactional(readOnly = true)
    public WorldSearchResult searchWorlds(String searchQuery, int offset, int limit) {
        log.debug("Searching worlds: query='{}', offset={}, limit={}", searchQuery, offset, limit);

        // Guard against invalid pagination limits (avoid division by zero)
        if (limit < 1) {
            limit = 1;
        }
        if (offset < 0) {
            offset = 0;
        }

        // Calculate page number from offset
        int pageNumber = offset / limit;
        Pageable pageable = PageRequest.of(pageNumber, limit);

        Page<WWorld> page;
        if (searchQuery != null && !searchQuery.isBlank()) {
            // Search with filter (MongoDB regex search across multiple fields)
            String searchPattern = searchQuery; // MongoDB regex, no need to add .*
            page = repository.findBySearchQuery(searchPattern, pageable);
        } else {
            // No filter, just pagination
            page = repository.findAllBy(pageable);
        }

        log.debug("Found {} worlds (total: {})", page.getNumberOfElements(), page.getTotalElements());

        return new WorldSearchResult(page.getContent(), (int) page.getTotalElements(), offset, limit);
    }

    /**
     * Find all zones for a main world.
     * Zones are worlds whose worldId starts with "regionId:worldName:" and have a non-empty zone part.
     *
     * @param mainWorldId The main world's worldId (must be a main world, not zone/instance)
     * @return List of zone worlds
     */
    @Transactional(readOnly = true)
    public List<WWorld> findZonesForMainWorld(String mainWorldId) {
        WorldId parsed = WorldId.unchecked(mainWorldId);
        if (!parsed.isMain()) {
            log.warn("findZonesForMainWorld called with non-main worldId: {}", mainWorldId);
            return List.of();
        }
        String prefix = mainWorldId + ":";
        return repository.findByWorldIdStartingWith(prefix).stream()
                .filter(w -> {
                    WorldId wid = WorldId.unchecked(w.getWorldId());
                    return wid.isZone() && !wid.isInstance();
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<WWorld> findByRegionId(String regionId) {
        return repository.findByRegionId(regionId);
    }

    /**
     * Checks if any worlds exist in the specified region.
     *
     * @param regionId The regionId to check
     * @return true if at least one world exists in the region, false otherwise
     */
    @Transactional(readOnly = true)
    public boolean existsWorldsInRegion(String regionId) {
        if (regionId == null || regionId.isBlank()) {
            return false;
        }
        return !repository.findByRegionId(regionId).isEmpty();
    }

    /**
     * Initializes Era 1 for a new world by setting currentEra to 1
     * and linuxEpocheDeltaMinutes to the current time.
     *
     * @param info The WorldInfo to initialize (must not be null)
     */
    private void initializeEra(WorldInfo info) {
        if (info == null) {
            return;
        }

        // Ensure settings exist
        if (info.getSettings() == null) {
            info.setSettings(new de.mhus.nimbus.generated.types.WorldInfoSettingsDTO());
        }

        // Ensure worldTime exists
        if (info.getSettings().getWorldTime() == null) {
            info.getSettings().setWorldTime(new de.mhus.nimbus.generated.types.WorldInfoSettingsDTOWorldTimeDTO());
        }

        var worldTime = info.getSettings().getWorldTime();

        // Set Era 1
        worldTime.setCurrentEra(1);

        // Set epoch delta to current time (start of Era 1)
        long currentUnixMinutes = System.currentTimeMillis() / 60000L;
        worldTime.setLinuxEpocheDeltaMinutes(currentUnixMinutes);

        log.debug("Initialized Era 1 with epoch delta: {}", currentUnixMinutes);
    }

    /**
     * Initializes default environment scripts for a new world.
     * Registers weather scenarios, daytime transitions, and season scripts.
     * Scripts reference assets in the shared n: collection.
     *
     * @param info The WorldInfo to initialize (must not be null)
     */
    private void initializeDefaultEnvironmentScripts(WorldInfo info) {
        if (info == null) {
            return;
        }

        // Ensure settings exist
        if (info.getSettings() == null) {
            info.setSettings(new de.mhus.nimbus.generated.types.WorldInfoSettingsDTO());
        }

        // Only set defaults if no scripts are configured yet
        if (info.getSettings().getEnvironmentScripts() != null
                && !info.getSettings().getEnvironmentScripts().isEmpty()) {
            log.debug("Environment scripts already configured, skipping defaults");
            return;
        }

        var scripts = new ArrayList<de.mhus.nimbus.generated.types.WorldInfoSettingsDTOEnvironmentScriptsDTO>();

        // Daytime transition scripts (triggered by World Time System)
        scripts.add(envScript("daytime_change_morning", "n:scrawl/weather_daytime_morning.scrawl.json"));
        scripts.add(envScript("daytime_change_day", "n:scrawl/weather_daytime_day.scrawl.json"));
        scripts.add(envScript("daytime_change_evening", "n:scrawl/weather_daytime_evening.scrawl.json"));
        scripts.add(envScript("daytime_change_night", "n:scrawl/weather_daytime_night.scrawl.json"));

        // Season scripts (triggered by World Time System)
        scripts.add(envScript("season_spring", "n:scrawl/weather_season_spring.scrawl.json"));
        scripts.add(envScript("season_summer", "n:scrawl/weather_season_summer.scrawl.json"));
        scripts.add(envScript("season_autumn", "n:scrawl/weather_season_autumn.scrawl.json"));
        scripts.add(envScript("season_winter", "n:scrawl/weather_season_winter.scrawl.json"));

        // Weather scenarios (triggered by server weather system)
        scripts.add(envScript("clear", "n:scrawl/weather_clear.scrawl.json"));
        scripts.add(envScript("cloudy", "n:scrawl/weather_cloudy.scrawl.json"));
        scripts.add(envScript("overcast", "n:scrawl/weather_overcast.scrawl.json"));
        scripts.add(envScript("rain", "n:scrawl/weather_rain.scrawl.json"));
        scripts.add(envScript("snow", "n:scrawl/weather_snow.scrawl.json"));
        scripts.add(envScript("fog", "n:scrawl/weather_fog.scrawl.json"));
        scripts.add(envScript("wind", "n:scrawl/weather_wind.scrawl.json"));
        scripts.add(envScript("thunderstorm", "n:scrawl/weather_thunderstorm.scrawl.json"));
        scripts.add(envScript("blizzard", "n:scrawl/weather_blizzard.scrawl.json"));
        scripts.add(envScript("sandstorm", "n:scrawl/weather_sandstorm.scrawl.json"));
        scripts.add(envScript("heatwave", "n:scrawl/weather_heatwave.scrawl.json"));
        scripts.add(envScript("eclipse", "n:scrawl/weather_eclipse.scrawl.json"));
        scripts.add(envScript("aurora", "n:scrawl/weather_aurora.scrawl.json"));
        scripts.add(envScript("meteor_shower", "n:scrawl/weather_meteor_shower.scrawl.json"));
        scripts.add(envScript("volcanic_ash", "n:scrawl/weather_volcanic_ash.scrawl.json"));

        info.getSettings().setEnvironmentScripts(scripts);
        log.debug("Initialized {} default environment scripts", scripts.size());
    }

    private static de.mhus.nimbus.generated.types.WorldInfoSettingsDTOEnvironmentScriptsDTO envScript(
            String name, String script) {
        return de.mhus.nimbus.generated.types.WorldInfoSettingsDTOEnvironmentScriptsDTO.builder()
                .name(name)
                .script(script)
                .build();
    }

    @Transactional
    public WWorld createWorld(WorldId worldId, WorldInfo info) {
        if (repository.existsByWorldId(worldId.getId())) {
            throw new IllegalStateException("WorldId bereits vorhanden: " + worldId);
        }

        // Initialize Era 1 with current time
        initializeEra(info);

        // Initialize default environment scripts (weather, daytime, seasons)
        initializeDefaultEnvironmentScripts(info);

        // Ensure admin is always owner of new worlds
        Set<String> owners = new HashSet<>();
        String admin = getAdminUsername();
        if (admin != null && !admin.isBlank()) {
            owners.add(admin);
        }

        WWorld entity = WWorld.builder()
                .worldId(worldId.getId())
                .regionId(worldId.getRegionId())
                .publicData(info)
                .owner(owners)
                .epoches(List.of(WEpochMeta.builder()
                        .epoch(0)
                        .name("base")
                        .description("Base world")
                        .build()))
                .build();
        entity.touchForCreate();
        repository.save(entity);
        editorWorldAccessService.evictAll();
        log.debug("WWorld angelegt: {} (Era 1 started, Epoch 0 created, admin owner: {})", worldId, admin);
        return entity;
    }

    @Transactional
    public Optional<WWorld> updateWorld(WorldId worldId, java.util.function.Consumer<WWorld> updater) {
        return repository.findByWorldId(worldId.getId()).map(existing -> {
            updater.accept(existing);
            existing.touchForUpdate();
            repository.save(existing);
            editorWorldAccessService.evictAll();
            log.debug("WWorld aktualisiert: {}", worldId);
            return existing;
        });
    }

    @Transactional
    public WWorld save(WWorld world) {
        world.touchForUpdate();
        WWorld saved = repository.save(world);
        editorWorldAccessService.evictAll();
        log.debug("WWorld gespeichert: {}", world.getWorldId());
        return saved;
    }

    @Transactional
    public boolean deleteWorld(WorldId worldId) {
        return repository
                .findByWorldId(worldId.getId())
                .map(e -> {
                    repository.delete(e);
                    editorWorldAccessService.evictAll();
                    log.debug("WWorld geloescht: {}", worldId);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Copy an existing world as a new zone.
     * Creates a new world with zone worldId (sourceWorldId:zoneName).
     *
     * @param sourceWorldId The worldId of the world to copy
     * @param zoneName The name of the zone to create
     * @return The created zone world
     * @throws IllegalArgumentException if sourceWorldId is invalid or zoneName is blank
     * @throws IllegalStateException if source world not found or zone already exists
     */
    @Transactional
    public WWorld copyWorldAsZone(WorldId sourceWorldId, String zoneName) {
        // Validation
        if (zoneName == null || zoneName.isBlank()) {
            throw new IllegalArgumentException("zoneName cannot be null or blank");
        }

        // Ensure source is not already a zone or instance
        if (sourceWorldId.isZone()) {
            throw new IllegalArgumentException("Source world is already a zone: " + sourceWorldId);
        }
        if (sourceWorldId.isInstance()) {
            throw new IllegalArgumentException("Cannot create zone from instance world: " + sourceWorldId);
        }

        // Load source world
        WWorld sourceWorld = repository
                .findByWorldId(sourceWorldId.getId())
                .orElseThrow(() -> new IllegalStateException("Source world not found: " + sourceWorldId));

        // Build zone worldId: sourceWorldId:zoneName
        String zoneWorldIdStr = sourceWorldId.getId() + ":" + zoneName;
        WorldId zoneWorldId = WorldId.of(zoneWorldIdStr)
                .orElseThrow(() -> new IllegalArgumentException("Invalid zone worldId: " + zoneWorldIdStr));

        // Check if zone already exists
        if (repository.existsByWorldId(zoneWorldId.getId())) {
            throw new IllegalStateException("Zone already exists: " + zoneWorldId);
        }

        // Copy world data
        // Copy publicData and update worldId to match zone worldId
        de.mhus.nimbus.generated.types.WorldInfo zonePublicData = sourceWorld.getPublicData();
        zonePublicData.setWorldId(zoneWorldId.getId());

        WWorld zoneWorld = WWorld.builder()
                .worldId(zoneWorldId.getId())
                .regionId(sourceWorld.getRegionId())
                .description(sourceWorld.getDescription())
                .publicData(zonePublicData) // Copy publicData with updated worldId
                .enabled(sourceWorld.isEnabled())
                .instanceType(sourceWorld.getInstanceType())
                .maxPlayersPerInstance(sourceWorld.getMaxPlayersPerInstance())
                .groundLevel(sourceWorld.getGroundLevel())
                .seaLevel(sourceWorld.getSeaLevel())
                .groundBlockType(sourceWorld.getGroundBlockType())
                .seaBlockType(sourceWorld.getSeaBlockType())
                .owner(sourceWorld.getOwner())
                .editor(sourceWorld.getEditor())
                .supporter(sourceWorld.getSupporter())
                .player(sourceWorld.getPlayer())
                .publicFlag(sourceWorld.isPublicFlag())
                .weatherEffects(sourceWorld.getWeatherEffects())
                .build();

        zoneWorld.touchForCreate();
        repository.save(zoneWorld);

        log.info("Created zone world: {} (copied from {})", zoneWorldId, sourceWorldId);
        return zoneWorld;
    }

    /**
     * Find all world collections.
     * World collections are identified by WorldId entries starting with '@'.
     *
     * @return List of distinct WorldIds representing collections
     */
    @Transactional(readOnly = true)
    public List<WorldId> findWorldCollections() {
        return worldCollectionRepository.findAll().stream()
                .map(WWorldCollection::getWorldId)
                .filter(worldId -> worldId != null && worldId.startsWith("@"))
                .distinct()
                .map(WorldId::unchecked)
                .sorted()
                .collect(Collectors.toList());
    }

    /**
     * Find a specific world collection by WorldId.
     * Checks if the given WorldId is a collection and if it exists.
     *
     * @param worldId The WorldId to search for (must be a collection starting with '@')
     * @return Optional containing the WorldId if found, empty otherwise
     */
    @Transactional(readOnly = true)
    public Optional<WorldId> findWorldCollection(WorldId worldId) {
        if (!worldId.isCollection()) {
            log.debug("WorldId is not a collection: {}", worldId);
            return Optional.empty();
        }

        return worldCollectionRepository.findByWorldId(worldId.getId()).map(collection -> worldId);
    }

    /**
     * Check if a world collection exists.
     * Verifies that the WorldId is a collection and that it exists.
     *
     * @param worldId The WorldId to check (must be a collection starting with '@')
     * @return true if the collection exists, false otherwise
     */
    @Transactional(readOnly = true)
    public boolean existsWorldCollection(WorldId worldId) {
        if (!worldId.isCollection()) {
            return false;
        }

        return worldCollectionRepository.existsByWorldId(worldId.getId());
    }

    @Transactional(readOnly = true)
    public boolean existsWorldCollection(String worldId) {
        if (worldId == null || !worldId.startsWith("@")) {
            return false;
        }
        return worldCollectionRepository.existsByWorldId(worldId);
    }

    @Transactional(readOnly = true)
    public boolean existsWorld(String worldId) {
        if (worldId == null || worldId.startsWith("@")) {
            return false;
        }
        return repository.existsByWorldId(worldId);
    }

    /**
     * Deletes world collection entities for a region.
     * This deletes the WWorldCollection entities (datamain entries) for:
     * - @region:<regionName>
     * - @public:<regionName>
     *
     * Note: This only deletes the collection metadata, not the associated resources.
     * Resources should be deleted separately via delete-world-resources jobs.
     *
     * @param regionName The name of the region (not the MongoDB ID)
     */
    @Transactional
    public void deleteRegionCollectionEntities(String regionName) {
        if (regionName == null || regionName.isBlank()) {
            log.warn("Cannot delete region collection entities: regionName is null or blank");
            return;
        }

        String regionCollectionId = "@region:" + regionName;
        String publicCollectionId = "@public:" + regionName;

        try {
            worldCollectionRepository.deleteByWorldId(regionCollectionId);
            log.info("Deleted collection entity: {}", regionCollectionId);
        } catch (Exception e) {
            log.warn("Failed to delete collection entity {}: {}", regionCollectionId, e.getMessage());
        }

        try {
            worldCollectionRepository.deleteByWorldId(publicCollectionId);
            log.info("Deleted collection entity: {}", publicCollectionId);
        } catch (Exception e) {
            log.warn("Failed to delete collection entity {}: {}", publicCollectionId, e.getMessage());
        }
    }

    /**
     * Get the title for a world collection.
     * Returns the title if available, otherwise null.
     *
     * @param worldId The WorldId of the collection
     * @return The title if found and valid, null otherwise
     */
    @Transactional(readOnly = true)
    public String getWorldCollectionTitle(WorldId worldId) {
        if (!worldId.isCollection()) {
            return null;
        }

        return worldCollectionRepository
                .findByWorldId(worldId.getId())
                .map(WWorldCollection::getTitle)
                .orElse(null);
    }

    /**
     * Increments the current era for a world and resets the time epoch.
     * This sets the current time as the start of the new era by updating linuxEpocheDeltaMinutes
     * to the current Unix time in minutes. The duration of the completed era is recorded in eraHistory.
     *
     * @param worldId The WorldId to increment the era for
     * @return The updated WWorld, or empty if world not found or worldTime not configured
     * @throws IllegalStateException if publicData or worldTime settings are not configured
     */
    @Transactional
    public Optional<WWorld> incrementEra(WorldId worldId) {
        Optional<WWorld> worldOpt = repository.findByWorldId(worldId.getId());
        if (worldOpt.isEmpty()) {
            log.warn("Cannot increment era: World not found: {}", worldId);
            return Optional.empty();
        }

        WWorld world = worldOpt.get();
        WorldInfo publicData = world.getPublicData();

        if (publicData == null) {
            throw new IllegalStateException("Cannot increment era: publicData is null for world: " + worldId);
        }

        if (publicData.getSettings() == null || publicData.getSettings().getWorldTime() == null) {
            throw new IllegalStateException(
                    "Cannot increment era: worldTime settings not configured for world: " + worldId);
        }

        var worldTime = publicData.getSettings().getWorldTime();

        // Calculate current Unix time in minutes
        long currentUnixMinutes = System.currentTimeMillis() / 60000L;

        // Get current era (default to 1 if not set)
        Integer currentEra = worldTime.getCurrentEra();
        int newEra = (currentEra != null ? currentEra : 1) + 1;

        // Calculate era duration and add to history
        Long previousEpochDelta = worldTime.getLinuxEpocheDeltaMinutes();
        if (previousEpochDelta != null) {
            long eraDurationMinutes = currentUnixMinutes - previousEpochDelta;

            // Add to eraHistory (create mutable list if needed)
            List<Long> eraHistory = world.getEraHistory();
            if (eraHistory == null || eraHistory.isEmpty()) {
                eraHistory = new java.util.ArrayList<>();
            } else {
                eraHistory = new java.util.ArrayList<>(eraHistory);
            }
            eraHistory.add(eraDurationMinutes);
            world.setEraHistory(eraHistory);

            log.info(
                    "Era {} completed for world {}: duration {} minutes ({} days)",
                    currentEra,
                    worldId,
                    eraDurationMinutes,
                    eraDurationMinutes / 1440.0);
        } else {
            log.warn("Cannot calculate era duration for world {}: no previous epoch delta", worldId);
        }

        // Update worldTime: increment era and set new epoch delta
        worldTime.setCurrentEra(newEra);
        worldTime.setLinuxEpocheDeltaMinutes(currentUnixMinutes);

        // Save changes
        world.touchForUpdate();
        repository.save(world);

        log.info(
                "Incremented era for world {}: Era {} -> Era {}, new epoch delta: {} minutes",
                worldId,
                currentEra,
                newEra,
                currentUnixMinutes);

        return Optional.of(world);
    }

    /**
     * Skips time in a world by adjusting the linuxEpocheDeltaMinutes backwards.
     * This makes the world time advance without real time passing.
     * Uses the world's time configuration (minutesPerHour, hoursPerDay, etc.) for conversion.
     *
     * @param worldId The WorldId to skip time for
     * @param minutes Minutes to skip (optional, default 0)
     * @param hours Hours to skip (optional, default 0)
     * @param days Days to skip (optional, default 0)
     * @param months Months to skip (optional, default 0)
     * @param years Years to skip (optional, default 0)
     * @return The updated WWorld, or empty if world not found
     * @throws IllegalStateException if publicData or worldTime settings are not configured
     */
    @Transactional
    public Optional<WWorld> skipTime(
            WorldId worldId, Integer minutes, Integer hours, Integer days, Integer months, Integer years) {
        Optional<WWorld> worldOpt = repository.findByWorldId(worldId.getId());
        if (worldOpt.isEmpty()) {
            log.warn("Cannot skip time: World not found: {}", worldId);
            return Optional.empty();
        }

        WWorld world = worldOpt.get();
        WorldInfo publicData = world.getPublicData();

        if (publicData == null) {
            throw new IllegalStateException("Cannot skip time: publicData is null for world: " + worldId);
        }

        if (publicData.getSettings() == null || publicData.getSettings().getWorldTime() == null) {
            throw new IllegalStateException(
                    "Cannot skip time: worldTime settings not configured for world: " + worldId);
        }

        var worldTime = publicData.getSettings().getWorldTime();

        // Get time configuration (with defaults)
        int minutesPerHour = worldTime.getMinutesPerHour() != null ? worldTime.getMinutesPerHour() : 60;
        int hoursPerDay = worldTime.getHoursPerDay() != null ? worldTime.getHoursPerDay() : 24;
        int daysPerMonth = worldTime.getDaysPerMonth() != null ? worldTime.getDaysPerMonth() : 30;
        int monthsPerYear = worldTime.getMonthsPerYear() != null ? worldTime.getMonthsPerYear() : 12;

        // Calculate total minutes to skip
        long totalMinutes = 0;

        if (minutes != null && minutes > 0) {
            totalMinutes += minutes;
        }

        if (hours != null && hours > 0) {
            totalMinutes += (long) hours * minutesPerHour;
        }

        if (days != null && days > 0) {
            totalMinutes += (long) days * minutesPerHour * hoursPerDay;
        }

        if (months != null && months > 0) {
            totalMinutes += (long) months * daysPerMonth * minutesPerHour * hoursPerDay;
        }

        if (years != null && years > 0) {
            totalMinutes += (long) years * monthsPerYear * daysPerMonth * minutesPerHour * hoursPerDay;
        }

        if (totalMinutes == 0) {
            log.warn("Cannot skip time: no time specified for world: {}", worldId);
            return Optional.of(world);
        }

        // Get current epoch delta (initialize if not set)
        Long currentEpochDelta = worldTime.getLinuxEpocheDeltaMinutes();
        if (currentEpochDelta == null) {
            // Initialize to current time if not set
            currentEpochDelta = System.currentTimeMillis() / 60000L;
            log.info("Initializing linuxEpocheDeltaMinutes for world {}: {}", worldId, currentEpochDelta);
        }

        // Reduce epoch delta to advance world time
        long newEpochDelta = currentEpochDelta - totalMinutes;
        worldTime.setLinuxEpocheDeltaMinutes(newEpochDelta);

        // Save changes
        world.touchForUpdate();
        repository.save(world);

        log.info(
                "Skipped time for world {}: {} minutes ({} hours, {} days) - epoch delta: {} -> {}",
                worldId,
                totalMinutes,
                totalMinutes / (double) minutesPerHour,
                totalMinutes / (double) (minutesPerHour * hoursPerDay),
                currentEpochDelta,
                newEpochDelta);

        return Optional.of(world);
    }

    /**
     * Get the current world time as a formatted string for display.
     * Format: "@era, @year.month.day, hour:minute"
     * Also includes season info if available.
     *
     * @param worldId the WorldId to get time for
     * @return formatted time string, or null if world not found or time not configured
     */
    public String getFormattedWorldTime(WorldId worldId) {
        var worldOpt = getByWorldId(worldId);
        if (worldOpt.isEmpty()) return null;

        var world = worldOpt.get();
        var publicData = world.getPublicData();
        if (publicData == null
                || publicData.getSettings() == null
                || publicData.getSettings().getWorldTime() == null) {
            return null;
        }

        var wt = publicData.getSettings().getWorldTime();
        if (wt.getLinuxEpocheDeltaMinutes() == null || wt.getLinuxEpocheDeltaMinutes() == 0) return null;

        int minuteScaling = wt.getMinuteScaling() != null ? wt.getMinuteScaling() : 1;
        int minutesPerHour = wt.getMinutesPerHour() != null ? wt.getMinutesPerHour() : 60;
        int hoursPerDay = wt.getHoursPerDay() != null ? wt.getHoursPerDay() : 24;
        int daysPerMonth = wt.getDaysPerMonth() != null ? wt.getDaysPerMonth() : 30;
        int monthsPerYear = wt.getMonthsPerYear() != null ? wt.getMonthsPerYear() : 12;
        int era = wt.getCurrentEra() != null ? wt.getCurrentEra() : 1;

        long currentUnixMinutes = System.currentTimeMillis() / 60000L;
        long realElapsedMinutes = currentUnixMinutes - wt.getLinuxEpocheDeltaMinutes();
        long worldMinute = realElapsedMinutes * minuteScaling;

        long remaining = worldMinute;
        long minute = remaining % minutesPerHour;
        remaining /= minutesPerHour;
        long hour = remaining % hoursPerDay;
        remaining /= hoursPerDay;
        long day = (remaining % daysPerMonth) + 1;
        remaining /= daysPerMonth;
        long month = (remaining % monthsPerYear) + 1;
        remaining /= monthsPerYear;
        long year = remaining + 1;

        String timeStr = String.format("@%d, @%d.%d.%d, %d:%02d", era, year, month, day, hour, minute);

        String season = getSeasonName(publicData.getSeasonStatus(), publicData.getSeasonProgress());
        if (season != null) {
            timeStr = season + " | " + timeStr;
        }

        return timeStr;
    }

    /**
     * Get the season name with progress percentage.
     */
    public static String getSeasonName(int seasonStatus, double seasonProgress) {
        String progressStr = String.format("%.1f%%", seasonProgress * 100);
        return switch (seasonStatus) {
            case 1 -> "Winter " + progressStr;
            case 2 -> "Spring " + progressStr;
            case 3 -> "Summer " + progressStr;
            case 4 -> "Autumn " + progressStr;
            default -> null;
        };
    }

    /**
     * Returns the epoch chain from the given epochId back to the root (epoch 0).
     * Follows the parentEpoch references to build the lineage.
     *
     * @param worldId The base worldId
     * @param epochId The epoch to start from
     * @return Ordered list of WEpochMeta from epochId back to the root, empty if world or epoch not found
     */
    @Transactional(readOnly = true)
    public List<WEpochMeta> getEpochOrder(String worldId, int epochId) {
        // Epochs belong to the main world, zones and instances have none of their own
        String baseWorldId =
                WorldId.of(worldId).map(wid -> wid.toMainWorld().getId()).orElse(worldId);
        Optional<WWorld> worldOpt = repository.findByWorldId(baseWorldId);
        if (worldOpt.isEmpty()) {
            log.warn("getEpochOrder: world not found: {}", worldId);
            return List.of();
        }

        WWorld world = worldOpt.get();
        List<WEpochMeta> allEpochs = world.getEpoches();
        if (allEpochs == null || allEpochs.isEmpty()) {
            return List.of();
        }

        // Build lookup map
        java.util.Map<Integer, WEpochMeta> epochMap = new java.util.HashMap<>();
        for (WEpochMeta meta : allEpochs) {
            epochMap.put(meta.getEpoch(), meta);
        }

        // Walk the chain from epochId to root
        List<WEpochMeta> chain = new ArrayList<>();
        Set<Integer> visited = new HashSet<>();
        Integer current = epochId;

        while (current != null) {
            if (visited.contains(current)) {
                log.warn(
                        "getEpochOrder: circular parentEpoch reference detected at epoch {} in world {}",
                        current,
                        worldId);
                break;
            }
            WEpochMeta meta = epochMap.get(current);
            if (meta == null) {
                log.warn("getEpochOrder: epoch {} not found in world {}", current, worldId);
                break;
            }
            visited.add(current);
            chain.add(meta);
            current = meta.getParentEpoch();
        }

        return chain;
    }

    /**
     * Result wrapper for world search with pagination info.
     */
    public record WorldSearchResult(List<WWorld> worlds, int totalCount, int offset, int limit) {}
}
