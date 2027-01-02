package de.mhus.nimbus.world.life.service;

import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.behavior.BehaviorRegistry;
import de.mhus.nimbus.world.life.behavior.CombatBehaviorHandler;
import de.mhus.nimbus.world.life.behavior.EntityBehavior;
import de.mhus.nimbus.world.life.behavior.RemotePathwayQueue;
import de.mhus.nimbus.world.life.model.ChunkCoordinate;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.redis.PathwayPublisher;
import de.mhus.nimbus.world.life.redis.RemoteCombatFeedbackPublisher;
import de.mhus.nimbus.world.life.redis.RemoteEntityActivationPublisher;
import de.mhus.nimbus.world.life.scene.ScenePart;
import de.mhus.nimbus.world.life.util.EntityServerData;
import de.mhus.nimbus.world.shared.gameplay.BaseEffectProcessor;
import de.mhus.nimbus.world.shared.gameplay.CombatConstants;
import de.mhus.nimbus.world.shared.gameplay.EntityCombatData;
import de.mhus.nimbus.world.shared.gameplay.Paralysis;
import de.mhus.nimbus.world.shared.gameplay.VitalValue;
import de.mhus.nimbus.world.shared.gameplay.WeaponUtil;
import de.mhus.nimbus.world.shared.redis.EntityStateRedisService;
import de.mhus.nimbus.world.shared.redis.EntityStatusPublisher;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.redis.VitalDeltaPublisher;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.EntitiesChangedMessage;
import de.mhus.nimbus.world.shared.world.EntitySchedulePhase;
import de.mhus.nimbus.world.shared.world.EpochSwitchMessage;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import de.mhus.nimbus.world.shared.world.WEntityService;
import de.mhus.nimbus.world.shared.world.WEntityType;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import de.mhus.nimbus.world.shared.world.WorldTimeService;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Main entity simulation service.
 *
 * Supports multi-world simulation across all enabled worlds.
 * Entities are loaded/unloaded dynamically based on chunk activation/deactivation
 * events from MultiWorldChunkService.
 *
 * Responsibilities:
 * - Load entities when chunks activate (chunk-based)
 * - Unload entities when all their chunks deactivate
 * - Run simulation loop (every 1 second) for all worlds
 * - Manage entity simulation states per world
 * - Coordinate entity ownership across pods
 * - Generate pathways via behavior strategies
 * - Publish pathways to world-player pods
 * - Send Gone signals when entities are unloaded
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SimulatorService implements MultiWorldChunkService.WorldChunkChangeListener {

    private static final String MODEL_TYPE_ANIMAL = "animal";
    /** Command of the client: entity, seconds, text. */
    private static final String CMD_ENTITY_SAY = "entitySay";
    /** Half a tick, so a line is not later than it has to be too early. */
    private static final long LINE_TOLERANCE_MS = 500;

    private final WEntityService entityService;
    private final BehaviorRegistry behaviorRegistry;
    private final MultiWorldChunkService multiWorldChunkService;
    private final PathwayPublisher pathwayPublisher;
    private final EntityOwnershipService ownershipService;
    private final EntityStatusPublisher entityStatusPublisher;
    private final WWorldService worldService;
    private final VitalDeltaPublisher vitalDeltaPublisher;
    private final EntityStateRedisService entityStateRedisService;
    private final CombatBehaviorHandler combatBehaviorHandler;
    private final de.mhus.nimbus.world.shared.world.WItemService itemService;
    private final WorldRedisMessagingService redisMessaging;
    private final WWorldInstanceService worldInstanceService;
    private final ObjectMapper objectMapper;
    private final de.mhus.nimbus.world.shared.team.WTeamService teamService;
    private final RemoteEntityActivationPublisher remoteEntityActivationPublisher;
    private final RemotePathwayQueue remotePathwayQueue;
    private final RemoteCombatFeedbackPublisher remoteCombatFeedbackPublisher;
    private final WorldTimeService worldTimeService;
    private final DefeatTriggerService defeatTriggerService;
    private final WEntityModelService entityModelService;
    private final SessionCommandService sessionCommandService;

    private final BaseEffectProcessor baseEffectProcessor = new BaseEffectProcessor();

    /**
     * Simulation states for all entities, grouped by world.
     * Maps worldId → (entityId → SimulationState)
     */
    private final Map<WorldId, Map<String, SimulationState>> worldSimulationStates = new ConcurrentHashMap<>();

    /**
     * Tracks which active chunks each entity references.
     * worldId → entityId → Set of chunkKeys
     * When all chunks for an entity are deactivated, the entity is unloaded.
     */
    private final Map<WorldId, Map<String, Set<String>>> entityActiveChunkRefs = new ConcurrentHashMap<>();

    /**
     * Cached WWorld instances per worldId.
     * Loaded on first access per world, invalidated when world is removed.
     */
    private final Map<WorldId, WWorld> worldCache = new ConcurrentHashMap<>();

    /**
     * Cached epoch per worldId (instance world).
     * Loaded from WWorldInstance on first access, updated on epoch switch.
     */
    private final Map<WorldId, Integer> worldEpoches = new ConcurrentHashMap<>();

    /**
     * Get cached WWorld for a worldId. Loads from DB on first access.
     */
    private WWorld getCachedWorld(WorldId worldId) {
        return worldCache.computeIfAbsent(
                worldId, id -> worldService.getByWorldId(id).orElse(null));
    }

    /**
     * Get cached epoch for a worldId. Loads from WWorldInstance on first access.
     * Returns 0 for non-instance worlds.
     */
    private int getWorldEpoch(WorldId worldId) {
        return worldEpoches.computeIfAbsent(worldId, id -> {
            if (id.isInstance()) {
                return worldInstanceService
                        .findByInstanceIdWithValidation(id.getId())
                        .map(instance -> instance.getEpoch())
                        .orElse(0);
            }
            return 0;
        });
    }

    @PostConstruct
    public void initialize() {
        log.info("Initializing SimulatorService — registering as WorldChunkChangeListener");
        multiWorldChunkService.addWorldChunkChangeListener(this);

        // Subscribe to epoch switch events for all worlds
        redisMessaging.subscribeToAllWorlds(EpochSwitchMessage.CHANNEL, (topic, message) -> handleEpochSwitch(message));
        log.info("Subscribed to epoch switch events for all worlds");
        redisMessaging.subscribeToAllWorlds(EntitiesChangedMessage.CHANNEL, this::handleEntitiesChanged);
    }

    private void handleEntitiesChanged(String topic, String message) {
        String baseWorldId =
                topic.substring("world:".length(), topic.lastIndexOf(":" + EntitiesChangedMessage.CHANNEL));
        Set<String> names = new HashSet<>(
                objectMapper.readValue(message, EntitiesChangedMessage.class).names());
        worldSimulationStates.keySet().stream()
                .filter(worldId -> worldId.matchesFullWorld(baseWorldId))
                .toList()
                .forEach(worldId -> refreshEntities(worldId, names));
    }

    /** Load single entities again that were created, changed or deleted, all others go on as they are. */
    void refreshEntities(WorldId worldId, Set<String> names) {
        Set<String> activeChunks = multiWorldChunkService.getActiveChunks(worldId).stream()
                .map(ChunkCoordinate::toKey)
                .collect(Collectors.toSet());
        List<WEntity> present = activeChunks.isEmpty()
                ? List.of()
                : entityService.findEnabledByChunks(worldId, activeChunks, getWorldEpoch(worldId)).stream()
                        .filter(entity -> names.contains(entity.getName()))
                        .filter(entity -> !isScheduledAbsent(entity, worldId))
                        .toList();
        Map<String, WEntity> presentByName = present.stream()
                .collect(Collectors.toMap(WEntity::getName, entity -> entity, (first, second) -> first));

        Map<String, SimulationState> worldStates =
                worldSimulationStates.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>());
        Map<String, Set<String>> chunkRefs =
                entityActiveChunkRefs.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>());
        for (String name : names) {
            if (!presentByName.containsKey(name)) {
                if (worldStates.containsKey(name)) {
                    unloadEntity(worldId, name);
                }
                continue;
            }
            SimulationState before = worldStates.remove(name);
            chunkRefs.remove(name);
            if (before != null
                    && !Objects.equals(
                            before.getEntity().getId(), presentByName.get(name).getId())) {
                // Another one with the same name, e.g. in the next epoch, did not die
                entityStateRedisService.removeAll(worldId.getId(), name);
            }
            if (before != null && ownershipService.isOwnedByThisPod(worldId, name)) {
                // It may have been in other chunks
                pathwayPublisher.cleanupEntityFromRedis(
                        worldId, name, before.getEntity().getAffectedChunks());
            }
        }
        loadEntities(worldId, present, activeChunks);
        log.info("World {}: Refreshed {} entities, {} of them are present", worldId, names.size(), present.size());
    }

    /**
     * Handle epoch switch event from Redis.
     * Only the affected instance goes on, the others stay in their epoch.
     */
    void handleEpochSwitch(String message) {
        try {
            EpochSwitchMessage epochSwitch = objectMapper.readValue(message, EpochSwitchMessage.class);
            // The epoch is known longer than the simulation runs
            worldEpoches.replaceAll((worldId, epoch) -> epochSwitch.concerns(worldId) ? epochSwitch.epoch() : epoch);
            List<WorldId> simulated = worldSimulationStates.keySet().stream()
                    .filter(epochSwitch::concerns)
                    .toList();
            for (WorldId worldId : simulated) {
                worldEpoches.put(worldId, epochSwitch.epoch());
                // Those of the old epoch disappear, those of the new one follow
                refreshEntities(
                        worldId, Set.copyOf(worldSimulationStates.get(worldId).keySet()));
                onChunksActivated(worldId, multiWorldChunkService.getActiveChunks(worldId));
                log.info(
                        "Epoch switch: {} is now in epoch {}, {} entities",
                        worldId,
                        epochSwitch.epoch(),
                        worldSimulationStates.get(worldId).size());
            }

        } catch (Exception e) {
            log.error("Failed to handle epoch switch: {}", message, e);
        }
    }

    @Override
    public void onChunksActivated(WorldId worldId, Set<ChunkCoordinate> added) {
        if (added == null || added.isEmpty()) return;

        Set<String> chunkKeys = added.stream().map(ChunkCoordinate::toKey).collect(Collectors.toSet());

        int epoch = getWorldEpoch(worldId);
        loadEntities(worldId, entityService.findEnabledByChunks(worldId, chunkKeys, epoch), chunkKeys);
    }

    private void loadEntities(WorldId worldId, List<WEntity> entities, Set<String> chunkKeys) {
        Map<String, SimulationState> worldStates =
                worldSimulationStates.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>());
        Map<String, Set<String>> chunkRefs =
                entityActiveChunkRefs.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>());

        List<SimulationState> newlyLoaded = new ArrayList<>();
        for (WEntity entity : entities) {
            String entityId = entity.getName();

            // Skip system/player entities
            if (entityId.startsWith("@")) continue;
            // Skip entities without position
            if (entity.getPosition() == null) continue;
            // Skip entities whose schedule says they are not present right now
            if (isScheduledAbsent(entity, worldId)) continue;

            // Track active chunk refs for this entity
            Set<String> entityChunks = chunkRefs.computeIfAbsent(entityId, k -> ConcurrentHashMap.newKeySet());
            entityChunks.addAll(chunkKeys);

            // Only create simulation state if not already loaded, a new one shows full health
            if (worldStates.containsKey(entityId)) continue;
            SimulationState state = createSimulationState(worldId, entity);
            if (worldStates.putIfAbsent(entityId, state) == null) {
                newlyLoaded.add(state);
            }
        }

        if (!newlyLoaded.isEmpty()) {
            log.info(
                    "World {}: Chunk activation loaded {} new entities ({} chunks activated)",
                    worldId,
                    newlyLoaded.size(),
                    chunkKeys.size());
            // Notify remote servers about REMOTE entity activations
            for (SimulationState s : newlyLoaded) {
                remoteEntityActivationPublisher.publishActivate(worldId, s.getEntity());
            }
            // Generate and publish initial pathways immediately so clients see entities right away
            generateInitialPathways(worldId, newlyLoaded);
        }
    }

    /**
     * Generate and publish initial pathways for newly loaded entities.
     * Called immediately after chunk activation to avoid waiting for the next simulation tick.
     */
    private void generateInitialPathways(WorldId worldId, List<SimulationState> newStates) {
        WWorld world = getCachedWorld(worldId);
        if (world == null) return;

        long currentTime = System.currentTimeMillis();
        List<EntityPathway> pathways = new ArrayList<>();

        for (SimulationState state : newStates) {
            WEntity entity = state.getEntity();
            String entityId = entity.getName();

            try {
                // Try to claim ownership
                String entityChunk = BlockUtil.toChunkKey(world, entity.getPosition());
                if (!ownershipService.claimEntity(worldId, entityId, entityChunk)) {
                    continue;
                }

                // Generate initial pathway
                Optional<EntityPathway> pathway = simulateEntity(entity, state, currentTime, worldId);
                pathway.ifPresent(pathways::add);

            } catch (Exception e) {
                log.warn(
                        "World {}: Failed to generate initial pathway for entity {}: {}",
                        worldId,
                        entityId,
                        e.getMessage());
            }
        }

        if (!pathways.isEmpty()) {
            Set<ChunkCoordinate> affectedChunks = calculateAffectedChunks(world, pathways);
            pathwayPublisher.publishPathways(worldId, pathways, affectedChunks);
            log.info("World {}: Published {} initial pathways for newly loaded entities", worldId, pathways.size());
        }
    }

    @Override
    public void onChunksDeactivated(WorldId worldId, Set<ChunkCoordinate> removed) {
        if (removed == null || removed.isEmpty()) return;

        Set<String> removedKeys = removed.stream().map(ChunkCoordinate::toKey).collect(Collectors.toSet());

        Map<String, SimulationState> worldStates = worldSimulationStates.get(worldId);
        Map<String, Set<String>> chunkRefs = entityActiveChunkRefs.get(worldId);

        if (chunkRefs == null || worldStates == null) return;

        List<String> entitiesToUnload = new ArrayList<>();

        for (Map.Entry<String, Set<String>> entry : chunkRefs.entrySet()) {
            String entityId = entry.getKey();
            Set<String> entityChunks = entry.getValue();

            // Remove deactivated chunks from this entity's active set
            entityChunks.removeAll(removedKeys);

            // If entity has no more active chunks, schedule for unload
            if (entityChunks.isEmpty()) {
                entitiesToUnload.add(entityId);
            }
        }

        for (String entityId : entitiesToUnload) {
            unloadEntity(worldId, entityId);
        }

        if (!entitiesToUnload.isEmpty()) {
            log.info(
                    "World {}: Chunk deactivation unloaded {} entities ({} chunks removed)",
                    worldId,
                    entitiesToUnload.size(),
                    removed.size());
        }
    }

    /** Stop to simulate an entity and let it disappear for the players. */
    private void unloadEntity(WorldId worldId, String entityId) {
        SimulationState state = worldSimulationStates.get(worldId).remove(entityId);
        entityActiveChunkRefs.get(worldId).remove(entityId);

        // Notify remote servers before unload
        if (state != null) {
            remoteEntityActivationPublisher.publishDeactivate(worldId, state.getEntity());
            remotePathwayQueue.remove(worldId.getId(), entityId);
        }

        // Release ownership
        ownershipService.releaseEntity(worldId, entityId);

        // Clean up Redis caches
        List<String> affectedChunks = state != null && state.getEntity().getAffectedChunks() != null
                ? state.getEntity().getAffectedChunks()
                : List.of();
        pathwayPublisher.cleanupEntityFromRedis(worldId, entityId, affectedChunks);

        // Send Gone signal to world-player
        entityStatusPublisher.publishStatusUpdate(
                worldId.getId(), entityId, Map.of(EntityStatusPublisher.GONE, 1), null);

        log.debug("World {}: Unloaded entity {}", worldId, entityId);
    }

    /**
     * Main simulation loop.
     * Runs every second (configurable via world.life.simulation-interval-ms).
     *
     * Simulates all entities across all enabled worlds.
     */
    @Scheduled(fixedDelayString = "#{${world.life.simulation-interval-ms:1000}}")
    public void simulationLoop() {
        long currentTime = System.currentTimeMillis();

        for (Map.Entry<WorldId, Map<String, SimulationState>> worldEntry : worldSimulationStates.entrySet()) {
            WorldId worldId = worldEntry.getKey();
            Map<String, SimulationState> simulationStates = worldEntry.getValue();

            try {
                simulateWorld(worldId, simulationStates, currentTime);
            } catch (Exception e) {
                log.error("Error simulating world {}: {}", worldId, e.getMessage(), e);
            }
        }
    }

    /**
     * Periodic diagnostic counter — logs state every 60 ticks (~1 minute).
     */
    private long diagnosticCounter;

    /**
     * Simulate entities for a single world.
     */
    private void simulateWorld(WorldId worldId, Map<String, SimulationState> simulationStates, long currentTime) {
        Set<ChunkCoordinate> activeChunks = multiWorldChunkService.getActiveChunks(worldId);

        boolean diagnosticTick = (diagnosticCounter++ % 60 == 0);

        if (activeChunks.isEmpty()) {
            if (diagnosticTick && !simulationStates.isEmpty()) {
                log.info(
                        "World {}: DIAG no active chunks, {} entities in memory but not simulated",
                        worldId,
                        simulationStates.size());
            }
            return;
        }

        if (diagnosticTick) {
            log.info(
                    "World {}: DIAG {} active chunks, {} entities loaded",
                    worldId,
                    activeChunks.size(),
                    simulationStates.size());
        }

        List<EntityPathway> newPathways = new ArrayList<>();
        WWorld world = getCachedWorld(worldId);
        if (world == null) {
            log.warn("World {}: World not found in cache or DB, skipping simulation", worldId);
            return;
        }
        int skippedOwnership = 0;
        int skippedNoPathway = 0;

        for (Map.Entry<String, SimulationState> entry : simulationStates.entrySet()) {
            String entityId = entry.getKey();
            SimulationState state = entry.getValue();
            WEntity entity = state.getEntity();

            try {
                // Entity is in worldSimulationStates → it was loaded by onChunksActivated.
                // No need to re-check chunk activity here; unloading is handled by onChunksDeactivated.
                String entityChunk = BlockUtil.toChunkKey(world, entity.getPosition());

                // Try to claim ownership if not already owned
                if (!ownershipService.isOwnedByThisPod(worldId, entityId)) {
                    boolean claimed = ownershipService.claimEntity(worldId, entityId, entityChunk);
                    if (!claimed) {
                        skippedOwnership++;
                        continue;
                    }
                    log.debug("World {}: Claimed entity {} in chunk {}", worldId, entityId, entityChunk);
                }

                // Simulate entity
                Optional<EntityPathway> pathway = simulateEntity(entity, state, currentTime, worldId);
                if (pathway.isPresent()) {
                    newPathways.add(pathway.get());
                } else {
                    skippedNoPathway++;
                }

            } catch (Exception e) {
                log.error("World {}: Error simulating entity {}: {}", worldId, entityId, e.getMessage(), e);
            }
        }

        if (diagnosticTick) {
            log.info(
                    "World {}: DIAG tick result: {} pathways, skipped: {} ownership, {} no-pathway",
                    worldId,
                    newPathways.size(),
                    skippedOwnership,
                    skippedNoPathway);
        }

        // Publish pathways to Redis
        if (!newPathways.isEmpty()) {
            Set<ChunkCoordinate> affectedChunks = calculateAffectedChunks(world, newPathways);
            pathwayPublisher.publishPathways(worldId, newPathways, affectedChunks);

            log.debug(
                    "World {}: Generated {} pathways, affecting {} chunks, Entities: {}",
                    worldId,
                    newPathways.size(),
                    affectedChunks.size(),
                    newPathways.stream().map(p -> p.getEntityId()).toList());
        }
    }

    /**
     * Simulate a single entity and generate pathway if needed.
     */
    private Optional<EntityPathway> simulateEntity(
            WEntity entity, SimulationState state, long currentTime, WorldId worldId) {

        // Who dies or has to fight leaves the scene, the others go on
        if (state.getLifecycleState() != SimulationState.LifecycleState.ALIVE || state.isInCombat()) {
            state.setScene(null);
        }

        // Handle death/respawn lifecycle
        if (state.getLifecycleState() != SimulationState.LifecycleState.ALIVE) {
            return handleLifecycleTick(entity, state, currentTime, worldId);
        }

        // Effects, regeneration and death, in a fight too
        processCombatTick(state, 1.0, worldId);
        if (state.getLifecycleState() != SimulationState.LifecycleState.ALIVE) {
            return Optional.empty();
        }

        // Check combat mode
        if (state.isInCombat()) {
            if (currentTime >= state.getCombatEndTime()) {
                state.exitCombat();
                log.debug("World {}: Entity {} combat ended (timeout)", worldId, entity.getName());
            } else {
                // Generate combat pathway
                holdAtCurrentPosition(state);
                int epoch = getWorldEpoch(worldId);
                EntityPathway combatPathway =
                        combatBehaviorHandler.generateCombatPathway(entity, state, currentTime, worldId, epoch);
                if (combatPathway != null) {
                    return finishPathway(entity, state, combatPathway, currentTime, worldId);
                }
            }
        }

        if (state.getScene() != null) {
            if (currentTime < state.getScene().endsAt()) {
                speak(worldId, state, currentTime);
                return Optional.empty();
            }
            state.setScene(null);
        }

        // Paralyzed outside of a fight, e.g. because the attacker is gone
        if (state.isParalyzed(Paralysis.MOVE)) {
            if (!state.isPathwayExpired(currentTime)) return Optional.empty();
            return finishPathway(entity, state, createIdlePathway(entity, currentTime, 1_000), currentTime, worldId);
        }

        // Check dialog pause — entity should stay idle while in dialog
        state.cleanupStaleDialogs();
        if (state.isInDialog() && state.isPathwayExpired(currentTime)) {
            // Generate idle pathway at current position for 10 seconds
            EntityPathway idlePathway = createIdlePathway(entity, currentTime, 10_000);
            return finishPathway(entity, state, idlePathway, currentTime, worldId);
        }

        String behaviorType = getBehaviorType(entity);
        EntityBehavior behavior = behaviorRegistry.getBehavior(behaviorType);

        if (behavior == null) {
            log.warn("World {}: Behavior not found: {}, entity: {}", worldId, behaviorType, entity.getName());
            return Optional.empty();
        }
        int epoch = getWorldEpoch(worldId);
        EntityPathway pathway = behavior.update(entity, state, currentTime, worldId, epoch);

        if (pathway != null) {
            return finishPathway(entity, state, pathway, currentTime, worldId);
        }

        return Optional.empty();
    }

    /** An entity of this pod begins to play its part. Who is dead, paralyzed or has to fight does not take part. */
    public void joinScene(WorldId worldId, ScenePart part) {
        SimulationState state = findSimulationState(worldId, part.actor());
        WWorld world = getCachedWorld(worldId);
        if (state == null
                || world == null
                || !ownershipService.isOwnedByThisPod(worldId, part.actor())
                || state.getLifecycleState() != SimulationState.LifecycleState.ALIVE
                || state.isInCombat()
                || state.isParalyzed(Paralysis.MOVE)) {
            return;
        }
        long now = System.currentTimeMillis();
        state.beginScene(part);
        finishPathway(state.getEntity(), state, part.pathway(), now, worldId);
        pathwayPublisher.publishPathways(
                worldId, List.of(part.pathway()), calculateAffectedChunks(world, List.of(part.pathway())));
        speak(worldId, state, now);
    }

    private void speak(WorldId worldId, SimulationState state, long currentTime) {
        state.nextLines(currentTime + LINE_TOLERANCE_MS)
                .forEach(line -> sessionCommandService.sendToWorld(
                        worldId.getId(),
                        CMD_ENTITY_SAY,
                        List.of(state.getEntity().getName(), String.valueOf(line.seconds()), line.text())));
    }

    /**
     * Finalize a pathway: update entity position, state, and return as Optional.
     */
    private Optional<EntityPathway> finishPathway(
            WEntity entity, SimulationState state, EntityPathway pathway, long currentTime, WorldId worldId) {
        List<Waypoint> waypoints = pathway.getWaypoints();
        if (waypoints != null && !waypoints.isEmpty()) {
            Waypoint lastWaypoint = waypoints.get(waypoints.size() - 1);
            entity.setPosition(lastWaypoint.getTarget());
            entity.setRotation(lastWaypoint.getRotation());
            var world = getCachedWorld(worldId);
            if (world != null) {
                updateEntityChunk(worldId, world, entity);
            }
        }

        state.setLastPathwayTime(currentTime);
        state.setCurrentPathway(pathway);
        state.updatePathwayEndTime();

        log.trace(
                "Generated pathway for entity {}: {} waypoints",
                entity.getName(),
                pathway.getWaypoints() != null ? pathway.getWaypoints().size() : 0);

        return Optional.of(pathway);
    }

    /**
     * Handle lifecycle transitions for dead/gone entities.
     * DEAD → (fade time) → GONE → (respawn time) → ALIVE
     */
    private Optional<EntityPathway> handleLifecycleTick(
            WEntity entity, SimulationState state, long currentTime, WorldId worldId) {
        long elapsed = currentTime - state.getLifecycleTimestamp();
        String entityId = entity.getName();

        if (state.getLifecycleState() == SimulationState.LifecycleState.DEAD) {
            if (elapsed >= state.getFadeTimeMs()) {
                // Fade time over → send gone, transition to GONE
                entityStatusPublisher.publishStatusUpdate(
                        worldId.getId(), entityId, Map.of(EntityStatusPublisher.GONE, 1), null);
                entityStateRedisService.setLifecycle(worldId.getId(), entityId, EntityStateRedisService.LIFECYCLE_GONE);
                state.setLifecycleState(SimulationState.LifecycleState.GONE);
                state.setLifecycleTimestamp(currentTime);
                log.info("World {}: Entity {} gone after death fade", worldId, entityId);
            }
        } else if (state.getLifecycleState() == SimulationState.LifecycleState.GONE) {
            if (elapsed >= state.getRespawnTimeMs()) {
                // Respawn time over → reset and respawn
                respawnEntity(entity, state, currentTime, worldId);
                return simulateEntity(entity, state, currentTime, worldId);
            }
        }
        return Optional.empty();
    }

    /**
     * Respawn entity: reset health, position to middlePoint, and lifecycle to ALIVE.
     */
    private void respawnEntity(WEntity entity, SimulationState state, long currentTime, WorldId worldId) {
        String entityId = entity.getName();

        // Reset health
        EntityCombatData combatData = state.getCombatData();
        if (combatData != null) {
            var health = combatData.getVital("health");
            if (health != null) {
                health.setCurrent(health.getBase());
                health.clamp();
            }
            combatData.getActiveEffects().removeIf(e -> !e.isPermanent());
        }

        // Reset position to middlePoint (spawn point)
        if (entity.getMiddlePoint() != null) {
            entity.setPosition(Vector3.builder()
                    .x(entity.getMiddlePoint().getX())
                    .y(entity.getMiddlePoint().getY())
                    .z(entity.getMiddlePoint().getZ())
                    .build());
            var world = getCachedWorld(worldId);
            if (world != null) {
                updateEntityChunk(worldId, world, entity);
            }
        }

        // Reset lifecycle, combat, and attackers
        state.setLifecycleState(SimulationState.LifecycleState.ALIVE);
        state.setLifecycleTimestamp(0);
        state.setCurrentPathway(null);
        state.exitCombat();
        state.setPathwayEndTime(0);
        state.getAttackers().clear();

        // Clear Redis state (absence = ALIVE, also removes looters)
        entityStateRedisService.removeAll(worldId.getId(), entityId);

        // Publish initial health after respawn
        if (combatData != null) {
            VitalValue health = combatData.getVital("health");
            if (health != null) {
                publishHealthStatus(worldId, entityId, health);
            }
        }

        // Notify remote servers about respawn
        if (entity.getType() == WEntityType.REMOTE && entity.getPosition() != null) {
            remoteCombatFeedbackPublisher.publishRespawned(
                    worldId,
                    entityId,
                    entity.getPosition().getX(),
                    entity.getPosition().getY(),
                    entity.getPosition().getZ());
        }

        log.info("World {}: Entity {} respawned at middlePoint", worldId, entityId);
    }

    /**
     * Revive a dead entity in place (no position reset).
     * Only works if the entity is in DEAD state (before GONE).
     * Resets health, clears effects, exits combat, and publishes status.
     *
     * @return true if the entity was revived
     */
    public boolean reviveEntity(WorldId worldId, SimulationState state) {
        if (state.getLifecycleState() != SimulationState.LifecycleState.DEAD) {
            return false;
        }

        WEntity entity = state.getEntity();
        String entityId = entity.getName();

        // Reset health
        EntityCombatData combatData = state.getCombatData();
        if (combatData != null) {
            var health = combatData.getVital("health");
            if (health != null) {
                health.setCurrent(health.getBase());
                health.clamp();
            }
            combatData.getActiveEffects().removeIf(e -> !e.isPermanent());
        }

        // Reset lifecycle, combat, and attackers (keep position)
        state.setLifecycleState(SimulationState.LifecycleState.ALIVE);
        state.setLifecycleTimestamp(0);
        state.setCurrentPathway(null);
        state.exitCombat();
        state.setPathwayEndTime(0);
        state.getAttackers().clear();

        // Clear Redis state (absence = ALIVE, also removes looters)
        entityStateRedisService.removeAll(worldId.getId(), entityId);

        // Publish health after revive
        if (combatData != null) {
            VitalValue health = combatData.getVital("health");
            if (health != null) {
                publishHealthStatus(worldId, entityId, health);
            }
        }

        log.info("World {}: Entity {} revived in place by player", worldId, entityId);
        return true;
    }

    /**
     * Force an entity to idle at its current position and publish the pathway immediately.
     * Used when a dialog starts to stop the entity from moving.
     */
    public void forceIdlePathway(WorldId worldId, String entityId, SimulationState state) {
        holdInPlace(worldId, state, 10_000);
        log.info("World {}: Forced idle pathway for entity {} (dialog pause)", worldId, entityId);
    }

    /** Stop an entity where it is at the moment, all players see it at once. */
    public void holdInPlace(WorldId worldId, SimulationState state, long durationMs) {
        holdAtCurrentPosition(state);
        WEntity entity = state.getEntity();
        long currentTime = System.currentTimeMillis();
        EntityPathway idlePathway = createIdlePathway(entity, currentTime, durationMs);

        state.setLastPathwayTime(currentTime);
        state.setCurrentPathway(idlePathway);
        state.updatePathwayEndTime();

        // Publish immediately so clients see the stop
        var chunks = calculateAffectedChunks(getCachedWorld(worldId), java.util.List.of(idlePathway));
        pathwayPublisher.publishPathways(worldId, java.util.List.of(idlePathway), chunks);
    }

    /**
     * Create an idle pathway that keeps the entity at its current position.
     */
    private EntityPathway createIdlePathway(WEntity entity, long currentTime, long durationMs) {
        var pos = entity.getPosition() != null
                ? entity.getPosition()
                : de.mhus.nimbus.shared.utils.TypeUtil.vector3(0.0, 0.0, 0.0);
        var rot = entity.getRotation() != null
                ? entity.getRotation()
                : de.mhus.nimbus.generated.types.Rotation.builder().y(0).build();
        return de.mhus.nimbus.generated.types.EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .queryAt(currentTime)
                .waypoints(java.util.List.of(
                        // Start waypoint at current position
                        de.mhus.nimbus.generated.types.Waypoint.builder()
                                .timestamp(currentTime)
                                .target(pos)
                                .rotation(rot)
                                .pose(de.mhus.nimbus.generated.types.ENTITY_POSES.IDLE)
                                .build(),
                        // End waypoint at same position (stay idle)
                        de.mhus.nimbus.generated.types.Waypoint.builder()
                                .timestamp(currentTime + durationMs)
                                .target(pos)
                                .rotation(rot)
                                .pose(de.mhus.nimbus.generated.types.ENTITY_POSES.IDLE)
                                .build()))
                .isLooping(false)
                .idlePose(de.mhus.nimbus.generated.types.ENTITY_POSES.IDLE)
                .build();
    }

    private String getBehaviorType(WEntity entity) {
        String behaviorModel = entity.getBehaviorModel();
        return (behaviorModel != null && !behaviorModel.isBlank()) ? behaviorModel : "PreyAnimalBehavior";
    }

    private Set<ChunkCoordinate> calculateAffectedChunks(WWorld world, List<EntityPathway> pathways) {
        var chunkSize = world.getPublicData().getChunkSize();
        Set<ChunkCoordinate> chunks = new HashSet<>();

        for (EntityPathway pathway : pathways) {
            if (pathway.getWaypoints() == null) continue;

            for (Waypoint waypoint : pathway.getWaypoints()) {
                Vector3 target = waypoint.getTarget();
                if (target == null) continue;

                int cx = (int) Math.floor(target.getX() / chunkSize);
                int cz = (int) Math.floor(target.getZ() / chunkSize);
                chunks.add(new ChunkCoordinate(cx, cz));
            }
        }

        return chunks;
    }

    /**
     * Try to claim an orphaned entity if it's in an active chunk.
     * Called by OrphanDetectionTask.
     */
    public void tryClaimOrphanedEntity(String entityId) {
        for (Map.Entry<WorldId, Map<String, SimulationState>> worldEntry : worldSimulationStates.entrySet()) {
            WorldId worldId = worldEntry.getKey();
            WWorld world = getCachedWorld(worldId);
            Map<String, SimulationState> simulationStates = worldEntry.getValue();

            SimulationState state = simulationStates.get(entityId);
            if (state == null) continue;
            if (world == null) continue;

            WEntity entity = state.getEntity();
            String entityChunk = BlockUtil.toChunkKey(world, entity.getPosition());

            if (entityChunk == null) {
                log.debug("Entity {} has no chunk information", entityId);
                return;
            }

            if (!multiWorldChunkService.isChunkActive(worldId, entityChunk)) {
                log.trace(
                        "Entity {} chunk not active in world {}, not claiming: chunk {}",
                        entityId,
                        worldId,
                        entityChunk);
                return;
            }

            boolean claimed = ownershipService.claimEntity(worldId, entityId, entityChunk);
            if (claimed) {
                log.info("Claimed orphaned entity {} in world {} chunk {}", entityId, worldId, entityChunk);
            }
            return;
        }

        log.debug("Entity not found in any world simulation states: {}", entityId);
    }

    /**
     * Find a simulation state by world and entity ID.
     *
     * @param worldId  World ID
     * @param entityId Entity ID (e.g., "cow2")
     * @return SimulationState or null if not loaded on this pod
     */
    public SimulationState findSimulationState(WorldId worldId, String entityId) {
        Map<String, SimulationState> worldStates = worldSimulationStates.get(worldId);
        if (worldStates == null) return null;
        return worldStates.get(entityId);
    }

    /** Living entities that are hit by an attack on the area, at the place where they are now */
    public List<SimulationState> findSimulationStatesInArea(WorldId worldId, Vector3 center, double radius) {
        Map<String, SimulationState> worldStates = worldSimulationStates.get(worldId);
        if (worldStates == null) return List.of();
        return worldStates.values().stream()
                .filter(state -> state.getLifecycleState() == SimulationState.LifecycleState.ALIVE)
                .filter(state -> WeaponUtil.isInArea(center, radius, getCurrentEntityPosition(state)))
                .toList();
    }

    /** Whether an attack on an entity can hit it: it lives and is in reach of the attacker. */
    public boolean canBeHit(SimulationState state, VitalDeltaBroadcastMessage attack) {
        return state.getLifecycleState() == SimulationState.LifecycleState.ALIVE
                && WeaponUtil.isInReach(attack, getCurrentEntityPosition(state));
    }

    public Map<String, SimulationState> getSimulationStates(WorldId worldId) {
        return worldSimulationStates.get(worldId);
    }

    /**
     * Reload all entities for a world from DB.
     * Clears existing simulation states and re-loads from currently active chunks.
     *
     * @return number of entities loaded
     */
    public int reloadEntities(WorldId worldId) {
        // Invalidate world cache so it's reloaded from DB
        worldCache.remove(worldId);
        // Note: worldEpoches is NOT invalidated here - it's managed by epoch switch or explicit set

        // Clear existing states
        Map<String, SimulationState> worldStates = worldSimulationStates.get(worldId);
        if (worldStates != null) {
            worldStates.clear();
        }
        Map<String, Set<String>> chunkRefs = entityActiveChunkRefs.get(worldId);
        if (chunkRefs != null) {
            chunkRefs.clear();
        }

        // Re-load from active chunks
        Set<ChunkCoordinate> activeChunks = multiWorldChunkService.getActiveChunks(worldId);
        if (activeChunks.isEmpty()) {
            log.info("World {}: No active chunks for reload", worldId);
            return 0;
        }

        onChunksActivated(worldId, activeChunks);

        int count = worldSimulationStates.containsKey(worldId)
                ? worldSimulationStates.get(worldId).size()
                : 0;
        log.info("World {}: Reloaded {} entities from {} active chunks", worldId, count, activeChunks.size());
        return count;
    }

    /**
     * Trigger an immediate combat tick for an entity that just entered combat via spread.
     * Generates a combat pathway and publishes it right away, so the entity reacts
     * without waiting for the next scheduled simulation tick.
     */
    public void triggerImmediateCombatTick(WorldId worldId, SimulationState state) {
        WEntity entity = state.getEntity();
        if (state.getLifecycleState() != SimulationState.LifecycleState.ALIVE) return;
        if (!state.isInCombat()) return;

        holdAtCurrentPosition(state);
        long currentTime = System.currentTimeMillis();
        int epoch = getWorldEpoch(worldId);
        EntityPathway combatPathway =
                combatBehaviorHandler.generateCombatPathway(entity, state, currentTime, worldId, epoch);
        if (combatPathway == null) return;

        finishPathway(entity, state, combatPathway, currentTime, worldId);

        // Publish single pathway immediately
        WWorld world = getCachedWorld(worldId);
        if (world != null) {
            Set<ChunkCoordinate> chunks = calculateAffectedChunks(world, List.of(combatPathway));
            pathwayPublisher.publishPathways(worldId, List.of(combatPathway), chunks);
        }

        log.debug("World {}: Immediate combat tick for entity {} (spread reaction)", worldId, entity.getName());
    }

    /**
     * Spread combat mode to nearby entities when an entity enters combat.
     * Radius is defined per entity via combat_spreadRadius property (0 = no spread).
     * Uses pathway interpolation for current positions.
     */
    public void spreadCombatMode(WorldId worldId, String attackedEntityId, String attackerEntityId, String sessionId) {
        Map<String, SimulationState> worldStates = worldSimulationStates.get(worldId);
        if (worldStates == null) return;

        SimulationState attackedState = worldStates.get(attackedEntityId);
        if (attackedState == null) return;

        double spreadRadius = EntityServerData.getDouble(attackedState.getEntity(), "combat_spreadRadius", 0);
        if (spreadRadius <= 0) return;

        Vector3 attackedPos = getCurrentEntityPosition(attackedState);
        if (attackedPos == null) return;

        long now = System.currentTimeMillis();

        for (SimulationState neighborState : worldStates.values()) {
            if (neighborState == attackedState) continue; // NOPMD: skip self by identity
            if (neighborState.getLifecycleState() != SimulationState.LifecycleState.ALIVE) continue;
            if (neighborState.isInCombat()) continue;
            if (neighborState.getCombatData() == null) continue;

            Vector3 neighborPos = getCurrentEntityPosition(neighborState);
            if (neighborPos == null) continue;

            double dist = distance(attackedPos, neighborPos);
            if (dist <= spreadRadius) {
                neighborState.setCombatStrategy(neighborState.getCombatData().getCombatStrategy());
                neighborState.enterCombat(attackerEntityId, sessionId, now);
                triggerImmediateCombatTick(worldId, neighborState);
                log.info(
                        "World {}: Combat spread from {} to {} (dist={}, radius={})",
                        worldId,
                        attackedEntityId,
                        neighborState.getEntity().getName(),
                        String.format("%.1f", dist),
                        spreadRadius);
            }
        }
    }

    /**
     * The entity position is the end of its pathway. If the pathway is replaced before the entity
     * is there, the new one has to start where the entity is now, otherwise it would jump.
     */
    private void holdAtCurrentPosition(SimulationState state) {
        state.getEntity().setPosition(getCurrentEntityPosition(state));
    }

    /**
     * Get current entity position by interpolating the active pathway.
     * Falls back to WEntity.position (spawn point) if no pathway exists.
     */
    public Vector3 getCurrentEntityPosition(SimulationState state) {
        var pathway = state.getCurrentPathway();
        if (pathway != null
                && pathway.getWaypoints() != null
                && !pathway.getWaypoints().isEmpty()) {
            var waypoints = pathway.getWaypoints();
            long now = System.currentTimeMillis();

            if (now <= waypoints.getFirst().getTimestamp()) {
                return waypoints.getFirst().getTarget();
            }
            if (now >= waypoints.getLast().getTimestamp()) {
                return waypoints.getLast().getTarget();
            }
            for (int i = 0; i < waypoints.size() - 1; i++) {
                var from = waypoints.get(i);
                var to = waypoints.get(i + 1);
                if (now >= from.getTimestamp() && now < to.getTimestamp()) {
                    double t = (double) (now - from.getTimestamp()) / (to.getTimestamp() - from.getTimestamp());
                    return Vector3.builder()
                            .x(from.getTarget().getX()
                                    + (to.getTarget().getX() - from.getTarget().getX()) * t)
                            .y(from.getTarget().getY()
                                    + (to.getTarget().getY() - from.getTarget().getY()) * t)
                            .z(from.getTarget().getZ()
                                    + (to.getTarget().getZ() - from.getTarget().getZ()) * t)
                            .build();
                }
            }
            return waypoints.getLast().getTarget();
        }
        // Fallback: entity spawn position
        return state.getEntity().getPosition();
    }

    private static double distance(Vector3 a, Vector3 b) {
        double dx = b.getX() - a.getX();
        double dy = b.getY() - a.getY();
        double dz = b.getZ() - a.getZ();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public int getEntityCount() {
        return worldSimulationStates.values().stream().mapToInt(Map::size).sum();
    }

    public Map<WorldId, Integer> getEntityCountPerWorld() {
        Map<WorldId, Integer> counts = new HashMap<>();
        worldSimulationStates.forEach((worldId, states) -> counts.put(worldId, states.size()));
        return counts;
    }

    public int getOwnedEntityCount() {
        return ownershipService.getOwnedEntityCount();
    }

    /**
     * Create a SimulationState and initialize combat data from entity properties if available.
     * Publishes initial health to Redis and clients so health bars show correct values from the start.
     */
    private SimulationState createSimulationState(WorldId worldId, WEntity entity) {
        SimulationState state = new SimulationState(entity);
        if (entity.getServer() != null) {
            EntityCombatData combatData = EntityCombatData.fromEntityProperties(entity.getServer());
            if (combatData != null) {
                state.setCombatData(combatData);
                state.setCombatStrategy(combatData.getCombatStrategy());
                // Load weapon and apply its effects to combat stats
                applyEntityWeapon(state, entity);

                // Publish initial health so clients show correct values
                VitalValue health = combatData.getVital("health");
                if (restoreDeath(worldId, state)) {
                    if (health != null) health.setCurrent(0);
                } else if (health != null) {
                    publishHealthStatus(worldId, entity.getName(), health);
                }

                log.debug(
                        "Initialized combat data for entity {}: health={}, strategy={}, weapon={}",
                        entity.getName(),
                        health != null ? health.getBase() : "none",
                        combatData.getCombatStrategy(),
                        combatData.getWeaponItemId());
            }
        }
        return state;
    }

    /**
     * An entity that died stays dead when it is loaded again, otherwise everybody would see it alive and could only
     * loot it. Its time goes on while it is not loaded.
     *
     * @return true if it is still dead
     */
    private boolean restoreDeath(WorldId worldId, SimulationState state) {
        String entityId = state.getEntity().getName();
        EntityStateRedisService.Death death =
                entityStateRedisService.findDeath(worldId.getId(), entityId).orElse(null);
        if (death == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        long goneAt = death.gone() ? death.since() : death.since() + state.getFadeTimeMs();
        if (now >= goneAt + state.getRespawnTimeMs()) {
            entityStateRedisService.removeAll(worldId.getId(), entityId);
            return false;
        }
        boolean gone = now >= goneAt;
        if (gone && !death.gone()) {
            entityStateRedisService.setLifecycle(worldId.getId(), entityId, EntityStateRedisService.LIFECYCLE_GONE);
        }
        state.setLifecycleState(gone ? SimulationState.LifecycleState.GONE : SimulationState.LifecycleState.DEAD);
        state.setLifecycleTimestamp(gone ? goneAt : death.since());
        return true;
    }

    /**
     * Load the entity's weapon and apply its effects to combat stats.
     * If combat_weapon is set in server properties, load the WItem and apply effects.
     * If no weapon is configured (fist), apply synthetic fist stats based on entity base values.
     * Animals have no hands, a weapon is ignored.
     */
    private void applyEntityWeapon(SimulationState state, WEntity entity) {
        EntityCombatData combatData = state.getCombatData();
        String weaponId = combatData.getWeaponItemId();
        if (CombatConstants.FIST_ITEM_ID.equals(weaponId)) {
            // Fist: synthetic base values already set via initBaseDefaults / fromEntityProperties
            return;
        }
        // Load real weapon from DB
        var worldId = WorldId.of(entity.getWorldId()).orElse(null);
        if (worldId == null) return;
        if (isAnimal(worldId, entity)) {
            log.warn("Weapon '{}' of entity {} is ignored, animals use no weapons", weaponId, entity.getName());
            combatData.setWeaponItemId(CombatConstants.FIST_ITEM_ID);
            return;
        }
        var weaponOpt = itemService.findByItemId(worldId, weaponId);
        if (weaponOpt.isEmpty()) {
            log.warn("Weapon item '{}' not found for entity {} — falling back to fist", weaponId, entity.getName());
            combatData.setWeaponItemId(CombatConstants.FIST_ITEM_ID);
            return;
        }
        var weapon = weaponOpt.get();
        state.setWeapon(weapon);
        if (weapon.getServer() == null) return;
        String effectsDef = weapon.getServer().get("effects");
        combatData.applyWeaponEffects(effectsDef);
    }

    private boolean isAnimal(WorldId worldId, WEntity entity) {
        String modelId = entity.getPublicData() != null ? entity.getPublicData().getModel() : null;
        return modelId != null
                && entityModelService
                        .findByModelId(worldId, modelId)
                        .map(model -> model.getPublicData() != null
                                && MODEL_TYPE_ANIMAL.equals(
                                        model.getPublicData().getType()))
                        .orElse(false);
    }

    /**
     * Process combat tick for an entity's combat data.
     * Runs effects, regen, and death check.
     */
    private void processCombatTick(SimulationState state, double deltaSeconds, WorldId worldId) {
        EntityCombatData combatData = state.getCombatData();
        if (combatData == null) return;

        List<VitalDeltaBroadcastMessage> outgoingDeltas = new ArrayList<>();
        String entityId = state.getEntity().getName();

        // Snapshot health before tick to detect changes from regen
        VitalValue health = combatData.getVital("health");
        double healthBefore = health != null ? health.getCurrent() : 0;

        boolean died =
                baseEffectProcessor.processTick(combatData, deltaSeconds, outgoingDeltas, worldId.getId(), entityId);

        // Publish outgoing deltas
        if (!outgoingDeltas.isEmpty()) {
            vitalDeltaPublisher.publishDeltas(outgoingDeltas);
        }

        if (died) {
            log.info("World {}: Entity {} died", worldId, entityId);
            handleEntityDeath(state, worldId);
        } else if (health != null && health.getCurrent() != healthBefore) {
            // Health changed (e.g. from regen) — publish status update to clients
            publishHealthStatus(worldId, entityId, health);
        }
    }

    private void publishHealthStatus(WorldId worldId, String entityId, VitalValue health) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("health", health.getCurrent());
        status.put("healthMax", health.getEffectiveMax());
        entityStatusPublisher.publishStatusUpdate(worldId.getId(), entityId, status, null);
        entityStateRedisService.updateHealth(worldId.getId(), entityId, health.getCurrent(), health.getEffectiveMax());
    }

    /**
     * Check if an entity with a schedule is currently absent (present=false).
     * Returns false (= not absent) if the entity has no schedule.
     */
    private boolean isScheduledAbsent(WEntity entity, WorldId worldId) {
        var schedule = entity.getSchedule();
        if (schedule == null || schedule.isEmpty()) return false;

        WWorld world = getCachedWorld(worldId);
        if (world == null || world.getPublicData() == null) return false;

        int currentHour = worldTimeService.getCurrentHourOfDay(world.getPublicData());
        for (EntitySchedulePhase phase : schedule) {
            if (phase.matchesHour(currentHour)) {
                return !phase.isPresent();
            }
        }
        // No matching phase — load normally
        return false;
    }

    /**
     * Handle entity death: publish death status and start death/respawn lifecycle.
     */
    private void handleEntityDeath(SimulationState state, WorldId worldId) {
        String entityId = state.getEntity().getName();

        // Publish death status to clients
        entityStatusPublisher.publishStatusUpdate(
                worldId.getId(), entityId, Map.of("health", 0.0, "healthMax", 0.0, "death", 1), null);

        // Store lifecycle and attackers (loot-eligible players) in Redis for cross-pod access
        entityStateRedisService.updateState(
                worldId.getId(), entityId, EntityStateRedisService.LIFECYCLE_DEAD, 0.0, 0.0);
        entityStateRedisService.setLooters(worldId.getId(), entityId, state.getAttackers());

        // Remove pathway from Redis so entity stops moving on clients
        pathwayPublisher.removePathway(worldId, entityId);

        // Notify remote servers about death
        if (state.getEntity().getType() == WEntityType.REMOTE) {
            String killerId = state.getAttackers().isEmpty()
                    ? null
                    : state.getAttackers().iterator().next();
            remoteCombatFeedbackPublisher.publishDied(worldId, entityId, killerId);
        }

        // Transition to DEAD lifecycle state
        state.setLifecycleState(SimulationState.LifecycleState.DEAD);
        state.setLifecycleTimestamp(System.currentTimeMillis());
        state.setCurrentPathway(null);
        state.exitCombat();

        log.info(
                "World {}: Entity {} died, fade time {}s, respawn time {}s, attackers: {}",
                worldId,
                entityId,
                state.getFadeTimeMs() / 1000,
                state.getRespawnTimeMs() / 1000,
                state.getAttackers());

        // Credit kill to teams of attackers (one kill per team, not per player)
        creditKillToTeams(state.getAttackers(), worldId);

        defeatTriggerService.onDefeat(worldId, getWorldEpoch(worldId), state.getEntity(), state.getAttackers());
    }

    /**
     * Credit one kill to each unique team that has an attacker in the set.
     * Only one kill per team per entity death, regardless of how many team members attacked.
     */
    private void creditKillToTeams(Set<String> attackers, WorldId worldId) {
        if (attackers == null || attackers.isEmpty()) return;
        try {
            String mainInstanceId = worldId.getFullMainInstance().getId();
            Set<String> creditedTeamIds = new HashSet<>();
            for (String attackerPlayerId : attackers) {
                var teamOpt = teamService.findActiveTeamForPlayer(worldId.getId(), mainInstanceId, attackerPlayerId);
                if (teamOpt.isPresent()) {
                    String teamId = teamOpt.get().getTeamId();
                    if (creditedTeamIds.add(teamId)) {
                        teamService.incrementParameterAtomic(
                                teamId, de.mhus.nimbus.world.shared.team.TeamParameter.KILLS, 1);
                        log.debug(
                                "World {}: Credited kill to team {} for attacker {}",
                                worldId,
                                teamId,
                                attackerPlayerId);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("World {}: Failed to credit kills to teams: {}", worldId, e.getMessage());
        }
    }

    /**
     * Keeps an entity's active-chunk references in sync with its position after it
     * moved (pathway finished / respawn). Without this a wandering entity keeps
     * only the chunk refs it was originally loaded with; once those deactivate it
     * is unloaded even though it has walked into another still-active chunk.
     */
    private void updateEntityChunk(WorldId worldId, WWorld world, WEntity entity) {
        if (entity.getPosition() == null) return;
        var chunkSize = world.getPublicData().getChunkSize();

        int cx = (int) Math.floor(entity.getPosition().getX() / chunkSize);
        int cz = (int) Math.floor(entity.getPosition().getZ() / chunkSize);
        String newChunk = cx + ":" + cz;

        Map<String, Set<String>> chunkRefs = entityActiveChunkRefs.get(worldId);
        if (chunkRefs == null) return;
        Set<String> entityChunks = chunkRefs.get(entity.getName());
        if (entityChunks == null || entityChunks.contains(newChunk)) return;

        // Only reference a chunk that is actually active, otherwise the entity
        // could never be unloaded (no deactivation event would ever remove it).
        boolean chunkActive =
                multiWorldChunkService.getActiveChunks(worldId).stream().anyMatch(c -> newChunk.equals(c.toKey()));
        if (chunkActive) {
            entityChunks.add(newChunk);
            log.trace(
                    "World {}: entity {} moved into active chunk {}, tracking it", worldId, entity.getName(), newChunk);
        }
    }
}
