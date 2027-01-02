package de.mhus.nimbus.world.player.session;

import de.mhus.nimbus.generated.network.ClientType;
import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.PlayerData;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.Gameplay;
import de.mhus.nimbus.world.shared.gameplay.GameplayData;
import de.mhus.nimbus.world.shared.world.WeatherEffect;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * Stateful player session for WebSocket connection.
 * Maintains connection state, authentication, and chunk subscriptions.
 */
@Data
@Slf4j
public class PlayerSession {

    private final WebSocketSession webSocketSession;

    private String sessionId;
    private PlayerData player;
    private String title;
    private WorldId worldId;
    private ClientType clientType;
    private String actor;
    private boolean safariClient;

    /**
     * Current epoch for this session. Volatile because it is written by EpochSwitchBroadcastListener
     * and read by multiple threads (chunk loading, gameplay, REST controllers).
     */
    private volatile int epoch;

    private SessionStatus status = SessionStatus.CONNECTED;

    private Instant connectedAt;
    private Instant lastPingAt;
    private Instant authenticatedAt;

    private Gameplay gameplay;
    private GameplayData gameplayData;

    public boolean isAuthenticated() {
        return status == SessionStatus.AUTHENTICATED;
    }

    /**
     * Check if session has EDITOR actor.
     * EDITOR sessions receive WEditCache overlays in chunks.
     */
    public boolean isEditActor() {
        return "EDITOR".equals(actor);
    }

    /**
     * Registered chunks (cx, cz coordinates as "cx:cz" format).
     * Client receives updates only for these chunks.
     */
    // Concurrent set: mutated by the WebSocket message thread while scheduled
    // publisher / epoch-switch / broadcast threads iterate or read it.
    private final Set<String> registeredChunks = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Ping interval in seconds (from world settings).
     */
    private int pingInterval = 30;

    /**
     * Entity position tracking for pathway generation.
     */
    private Vector3 lastPosition;

    private Rotation lastRotation;
    private Vector3 lastVelocity;
    private ENTITY_POSES lastPose;
    private Instant lastPositionUpdateAt;
    private boolean positionChanged;
    private Integer currentChunkX;
    private Integer currentChunkZ;
    private int chunkSize = 16;
    private int hexGridSize;

    /** Avoids a query as long as the player stays in the hex, null if it is not known yet. */
    private volatile GameModeOfHex gameModeOfHex;

    /** The mode of a hex can change with the epoch. */
    public record GameModeOfHex(HexVector2 hex, int epoch, String gameMode) {}

    /** Hex the player is in, the session gets the weather of it. Not set for editors. */
    private volatile HexVector2 currentHex;

    /** Title and background sound of the hex that were sent to the client. */
    private volatile String hexTitle;

    private volatile String hexAudio;

    /** Scenario of the weather that was sent to the client, null if there was none yet. */
    private volatile String weather;

    /** What the weather around the player does to thirst, stamina and walking. */
    private volatile WeatherEffect weatherEffect = WeatherEffect.NONE;

    // Team cache: team membership for this session
    private volatile String cachedTeamId;
    private volatile Set<String> cachedTeamMembers = new HashSet<>();

    // Occupation/Overlay state
    /** Active overlay EntityModel ID (null = no overlay active) */
    private String occupiedModelId;
    /** WItemPosition itemId if occupation is from a world item (null = backpack overlay) */
    private String occupiedItemId;
    /** Cached ItemBlockRef of the occupied world item, used to recreate it on release/disconnect */
    private ItemBlockRef occupiedItemRef;
    /** EntityModel ID the player looks like because of an effect (null = own model) */
    private String shapeModelId;

    /** What the player looks like: a mount hides the shape, null = own model */
    public String getOverlayModelId() {
        return occupiedModelId != null ? occupiedModelId : shapeModelId;
    }

    private final Object sendLock = new Object();

    public PlayerSession(WebSocketSession webSocketSession) {
        this.webSocketSession = webSocketSession;
        this.connectedAt = Instant.now();
        this.lastPingAt = Instant.now();
    }

    /**
     * Thread-safe send of a message via the WebSocket session.
     */
    public void sendMessage(WebSocketMessage<?> message) {
        synchronized (sendLock) {
            try {
                if (webSocketSession.isOpen()) {
                    webSocketSession.sendMessage(message);
                }
            } catch (Exception e) {
                log.warn("Failed to send message to session {}: {}", sessionId, e.getMessage());
            }
        }
    }

    /**
     * Check if session is still alive based on ping timeout.
     * deadline = lastPingAt + pingInterval*1000 + 10000 (10s buffer)
     */
    public boolean isAlive() {
        if (lastPingAt == null) return false;
        long deadlineMs = lastPingAt.toEpochMilli() + (pingInterval * 1000L) + 10000L;
        return Instant.now().toEpochMilli() < deadlineMs;
    }

    /**
     * Update last ping timestamp.
     */
    public void touch() {
        this.lastPingAt = Instant.now();
    }

    /**
     * Register chunk for updates.
     * @param cx chunk x coordinate
     * @param cz chunk z coordinate
     */
    public void registerChunk(int cx, int cz) {
        registeredChunks.add(chunkKey(cx, cz));
    }

    /**
     * Unregister chunk.
     * @param cx chunk x coordinate
     * @param cz chunk z coordinate
     */
    public void unregisterChunk(int cx, int cz) {
        registeredChunks.remove(chunkKey(cx, cz));
    }

    /**
     * Clear all registered chunks.
     */
    public void clearChunks() {
        registeredChunks.clear();
    }

    /**
     * Check if chunk is registered.
     */
    public boolean isChunkRegistered(int cx, int cz) {
        return registeredChunks.contains(chunkKey(cx, cz));
    }

    private String chunkKey(int cx, int cz) {
        return cx + ":" + cz;
    }

    /**
     * Update entity position tracking.
     * Detects ANY changes (position, rotation, velocity, pose) and updates chunk coordinates.
     *
     * @param position new position (can be null)
     * @param rotation new rotation (can be null)
     * @param velocity new velocity (can be null)
     * @param pose new pose (can be null)
     */
    public void updatePosition(Vector3 position, Rotation rotation, Vector3 velocity, ENTITY_POSES pose) {
        // Detect ANY change (position, rotation, velocity, pose)
        boolean changed = this.lastPosition == null
                || (position != null && !positionsEqual(this.lastPosition, position))
                || (rotation != null && !rotationsEqual(this.lastRotation, rotation))
                || (velocity != null && !velocitiesEqual(this.lastVelocity, velocity))
                || (pose != null && !pose.equals(this.lastPose));

        this.positionChanged = changed;
        this.lastPosition = position;
        this.lastRotation = rotation;
        this.lastVelocity = velocity;
        this.lastPose = pose;
        this.lastPositionUpdateAt = Instant.now();

        // Update chunk coordinates
        if (position != null) {
            this.currentChunkX = (int) Math.floor(position.getX() / chunkSize);
            this.currentChunkZ = (int) Math.floor(position.getZ() / chunkSize);
        }
    }

    /**
     * Check if position update is stale (older than timeout).
     *
     * @param timeoutMs timeout in milliseconds
     * @return true if update is stale or no update exists
     */
    public boolean isUpdateStale(long timeoutMs) {
        if (lastPositionUpdateAt == null) return true;
        return Instant.now().toEpochMilli() - lastPositionUpdateAt.toEpochMilli() > timeoutMs;
    }

    /**
     * Get entity ID in PlayerId format: "@userId:characterId"
     *
     * @return entity ID or null if player not set
     */
    public String getEntityId() {
        if (player == null || player.character() == null || player.character().getPublicData() == null) {
            return null;
        }
        // PlayerId is stored in character.publicData.playerId
        String playerId = player.character().getPublicData().getPlayerId();
        if (playerId == null) {
            return null;
        }

        // Ensure @ prefix is present
        if (!playerId.startsWith("@")) {
            return "@" + playerId;
        }
        return playerId;
    }

    /**
     * Compare two positions with tolerance.
     *
     * @param a first position
     * @param b second position
     * @return true if positions are equal within tolerance
     */
    private boolean positionsEqual(Vector3 a, Vector3 b) {
        if (a == null || b == null) return false;
        double threshold = 0.001; // 1mm tolerance
        return Math.abs(a.getX() - b.getX()) < threshold
                && Math.abs(a.getY() - b.getY()) < threshold
                && Math.abs(a.getZ() - b.getZ()) < threshold;
    }

    /**
     * Compare two rotations with tolerance.
     *
     * @param a first rotation
     * @param b second rotation
     * @return true if rotations are equal within tolerance
     */
    private boolean rotationsEqual(Rotation a, Rotation b) {
        if (a == null || b == null) return false;
        double threshold = 0.01; // ~0.6 degree tolerance
        return Math.abs(a.getY() - b.getY()) < threshold && Math.abs(a.getP() - b.getP()) < threshold;
    }

    /**
     * Compare two velocities with tolerance.
     *
     * @param a first velocity
     * @param b second velocity
     * @return true if velocities are equal within tolerance
     */
    private boolean velocitiesEqual(Vector3 a, Vector3 b) {
        if (a == null || b == null) return false;
        double threshold = 0.001; // 1mm/s tolerance
        return Math.abs(a.getX() - b.getX()) < threshold
                && Math.abs(a.getY() - b.getY()) < threshold
                && Math.abs(a.getZ() - b.getZ()) < threshold;
    }

    public Map<String, Object> serializeGameplay() {
        if (gameplay != null) {
            return gameplay.serialize(this);
        }
        return Map.of();
    }

    public enum SessionStatus {
        CONNECTED, // Connection established, not yet authenticated
        AUTHENTICATED, // Successfully authenticated
        DEPRECATED, // Connection lost or closing
        CLOSED // Connection closed
    }
}
