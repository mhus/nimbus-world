package de.mhus.nimbus.world.player.ws;

import de.mhus.nimbus.generated.network.ClientType;
import de.mhus.nimbus.shared.types.PlayerData;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.LocationService;
import de.mhus.nimbus.world.player.service.GameplayService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.session.SessionAuthenticatedConsumer;
import de.mhus.nimbus.world.player.session.SessionClosedConsumer;
import de.mhus.nimbus.world.shared.session.WSessionService;
import de.mhus.nimbus.world.shared.session.WSessionStatus;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;

/**
 * Manages all active player WebSocket sessions.
 * Provides session lookup and cleanup.
 * Synchronizes sessions with Redis via WSessionService.
 */
@Service
@Slf4j
public class SessionManager {

    private final WSessionService wSessionService;
    private final LocationService locationService;
    private final de.mhus.nimbus.world.shared.client.WorldClientService worldClientService;
    private final WWorldService worldService;
    private final WWorldInstanceService worldInstanceService;

    @Autowired
    @Lazy
    private de.mhus.nimbus.world.player.ws.redis.ChunkUpdateBroadcastListener chunkUpdateListener;

    @Autowired
    @Lazy
    private de.mhus.nimbus.world.player.ws.redis.BlockUpdateBroadcastListener blockUpdateListener;

    @Autowired
    @Lazy
    private de.mhus.nimbus.world.player.ws.redis.MovementBroadcastListener movementBroadcastListener;

    @Autowired
    @Lazy
    private de.mhus.nimbus.world.player.ws.redis.EpochSwitchBroadcastListener epochSwitchListener;

    @Autowired
    @Lazy
    private List<SessionClosedConsumer> sessionClosedConsumers;

    @Autowired
    @Lazy
    private List<SessionAuthenticatedConsumer> sessionAuthenticatedConsumers;

    @Autowired
    @Lazy
    private GameplayService gameplayService;

    public SessionManager(
            WSessionService wSessionService,
            LocationService locationService,
            de.mhus.nimbus.world.shared.client.WorldClientService worldClientService,
            WWorldService worldService,
            WWorldInstanceService worldInstanceService) {
        this.wSessionService = wSessionService;
        this.locationService = locationService;
        this.worldClientService = worldClientService;
        this.worldService = worldService;
        this.worldInstanceService = worldInstanceService;
    }

    private final Map<String, PlayerSession> sessionsByWebSocketId = new ConcurrentHashMap<>();
    private final Map<String, PlayerSession> sessionsBySessionId = new ConcurrentHashMap<>();

    /**
     * Register new WebSocket connection.
     */
    public PlayerSession createSession(WebSocketSession webSocketSession) {
        PlayerSession playerSession = new PlayerSession(webSocketSession);
        sessionsByWebSocketId.put(webSocketSession.getId(), playerSession);
        log.debug("Created session for WebSocket: {}", webSocketSession.getId());
        return playerSession;
    }

    /**
     * Get session by WebSocket ID.
     */
    public Optional<PlayerSession> getByWebSocketId(String webSocketId) {
        return Optional.ofNullable(sessionsByWebSocketId.get(webSocketId));
    }

    /**
     * Get session by session ID (after authentication).
     * Only locally known sessions are returned.
     */
    public Optional<PlayerSession> getBySessionId(String sessionId) {
        return Optional.ofNullable(sessionsBySessionId.get(sessionId));
    }

    /**
     * Remove session on disconnect.
     * Updates WSession in Redis to DEPRECATED.
     * Notifies SessionClosedConsumers for cleanup.
     * Notifies world-control for instance cleanup (fire-and-forget).
     */
    public void removeSession(String webSocketId) {
        PlayerSession session = sessionsByWebSocketId.remove(webSocketId);
        if (session != null) {
            String sessionId = session.getSessionId();
            if (sessionId != null) sessionsBySessionId.remove(sessionId);

            // The consumers save what the session holds, for that it must still count as authenticated. And
            // world-control may delete the instance as soon as it knows that the last player is gone.
            notifySessionClosed(session);
            session.setStatus(PlayerSession.SessionStatus.CLOSED);

            if (sessionId != null) {

                // Update WSession to DEPRECATED in Redis
                wSessionService.updateStatus(sessionId, WSessionStatus.CLOSED);
                log.info("Updated WSession to CLOSED on disconnect: sessionId={}", sessionId);

                // Notify world-control for instance cleanup (fire-and-forget)
                if (session.getWorldId() != null && session.getEntityId() != null) {
                    worldClientService.notifySessionClosed(session.getWorldId().getId(), session.getEntityId());
                }
            }

            log.debug("Removed session for WebSocket: {}", webSocketId);
        }
    }

    /**
     * Notify all SessionClosedConsumers.
     */
    private void notifySessionClosed(PlayerSession session) {
        for (SessionClosedConsumer consumer : sessionClosedConsumers) {
            try {
                consumer.onSessionClosed(session);
            } catch (Exception e) {
                log.error(
                        "SessionClosedConsumer failed: {}", consumer.getClass().getSimpleName(), e);
            }
        }
    }

    /**
     * Notify all SessionAuthenticatedConsumers.
     */
    private void notifySessionAuthenticated(PlayerSession session) {
        for (SessionAuthenticatedConsumer consumer : sessionAuthenticatedConsumers) {
            try {
                consumer.onSessionAuthenticated(session);
            } catch (Exception e) {
                log.error(
                        "SessionAuthenticatedConsumer failed: {}",
                        consumer.getClass().getSimpleName(),
                        e);
            }
        }
    }

    /**
     * Mark session as deprecated (connection lost, but keep session data).
     * Updates WSession in Redis to DEPRECATED.
     * Notifies world-control for instance cleanup (fire-and-forget).
     */
    public void deprecateSession(String webSocketId) {
        getByWebSocketId(webSocketId).ifPresent(session -> {
            session.setStatus(PlayerSession.SessionStatus.DEPRECATED);

            // Update WSession to DEPRECATED in Redis
            String sessionId = session.getSessionId();
            if (sessionId != null) {
                wSessionService.updateStatus(sessionId, WSessionStatus.CLOSED);
                log.info("Updated WSession to CLOSED (deprecated locally): sessionId={}", sessionId);

                // Notify world-control for instance cleanup (fire-and-forget)
                if (session.getWorldId() != null && session.getEntityId() != null) {
                    worldClientService.notifySessionClosed(session.getWorldId().getId(), session.getEntityId());
                }
            }

            log.debug("Deprecated session for WebSocket: {}", webSocketId);
        });
    }

    /**
     * Get all active sessions.
     */
    public Map<String, PlayerSession> getAllSessions() {
        return Map.copyOf(sessionsByWebSocketId);
    }

    /**
     * Find a session by entity ID (e.g., "@user:char").
     * Iterates over all sessions on this pod.
     *
     * @param entityId The entity ID to search for
     * @return The matching PlayerSession, or null if not found on this pod
     */
    public PlayerSession findByEntityId(String entityId) {
        if (entityId == null) return null;
        for (var session : sessionsByWebSocketId.values()) {
            if (entityId.equals(session.getEntityId())) {
                return session;
            }
        }
        return null;
    }

    /**
     * Count active sessions.
     */
    public int getSessionCount() {
        return sessionsByWebSocketId.size();
    }

    public void authenticateSession(
            PlayerSession session,
            String worldSessionId,
            WorldId worldId,
            PlayerData playerData,
            ClientType clientType,
            String actor) {
        var worldSessionX = wSessionService.get(worldSessionId);
        if (worldSessionX.isEmpty()) {
            log.warn("WSession not found for authentication: sessionId={}", worldSessionId);
            session.setStatus(PlayerSession.SessionStatus.DEPRECATED);
            return;
        }
        var worldSession = worldSessionX.get();
        if (worldSession.getStatus() != WSessionStatus.WAITING) {
            log.warn(
                    "WSession not in WAITING state for authentication: sessionId={} status={}",
                    worldSessionId,
                    worldSession.getStatus());
            session.setStatus(PlayerSession.SessionStatus.DEPRECATED);
            return;
        }
        if (!worldSession.getWorldId().equals(worldId.toString())) {
            log.warn(
                    "WSession worldId mismatch for authentication: sessionId={} expected={} actual={}",
                    worldSessionId,
                    worldSession.getWorldId(),
                    worldId);
            session.setStatus(PlayerSession.SessionStatus.DEPRECATED);
            return;
        }
        var world = worldService.getByWorldId(worldId).orElseThrow();
        if (!world.isEnabled()) {
            log.warn("World is not enabled for authentication: worldId={}", worldId);
            session.setStatus(PlayerSession.SessionStatus.DEPRECATED);
            return;
        }
        session.setPlayer(playerData);
        session.setActor(actor);
        session.setTitle(playerData.character().getPublicData().getTitle());
        session.setWorldId(worldId);
        session.setClientType(clientType);
        session.setStatus(PlayerSession.SessionStatus.AUTHENTICATED);
        session.setSessionId(worldSession.getId());

        // Set chunkSize and hexGridSize from world configuration
        session.setChunkSize(world.getPublicData().getChunkSize());
        session.setHexGridSize(world.getPublicData().getHexGridSize());

        // Set epoch from WWorldInstance (if instance world) or default 0
        int epoch = 0;
        if (worldId.isInstance()) {
            var instanceOpt = worldInstanceService.findByInstanceIdWithValidation(worldId.getId());
            if (instanceOpt.isPresent()) {
                epoch = instanceOpt.get().getEpoch();
            }
        }
        session.setEpoch(epoch);

        // init gameplay for session before registration
        gameplayService.initSessionGameplay(session, world);

        // register session
        wSessionService.updateStatus(worldSessionId, WSessionStatus.RUNNING);
        wSessionService.updatePlayerUrl(worldSessionId, locationService.getInternalServerUrl());

        sessionsBySessionId.put(worldSessionId, session);

        // Subscribe to Redis broadcasts for this world (once per world, thread-safe)
        // Only after authentication, when session is RUNNING
        chunkUpdateListener.subscribeToWorld(worldId.getId());
        blockUpdateListener.subscribeToWorld(worldId.getId());
        movementBroadcastListener.subscribeToWorld(worldId.getId());
        epochSwitchListener.subscribeToWorld(worldId.getId());

        log.debug(
                "Session authenticated and subscribed to broadcasts: sessionId={}, worldId={}, actor={}",
                worldSessionId,
                worldId.getId(),
                actor);

        // Notify SessionAuthenticatedConsumers (e.g., start persistence tick thread)
        notifySessionAuthenticated(session);
    }
}
