package de.mhus.nimbus.world.player.scheduled;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Periodically publishes all registered chunks to world-life pods.
 * Runs every minute (configurable) and sends a full list of chunks
 * from all authenticated sessions on this pod.
 *
 * This replaces the old request/response mechanism with a push-based approach.
 * world-life receives these updates and maintains chunks with TTL tracking.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChunkListPublisher {

    private final WorldRedisMessagingService redisMessaging;
    private final SessionManager sessionManager;
    private final ObjectMapper objectMapper;

    /**
     * Publish the registered chunks of all authenticated sessions, one list for each world or instance.
     * Runs at fixed intervals to keep world-life updated.
     */
    @Scheduled(fixedDelayString = "#{${world.player.chunk-publish-interval-ms:60000}}")
    public void publishChunkList() {
        try {
            // Get pod identifier for debugging
            String podId = System.getenv("HOSTNAME");
            if (podId == null || podId.isBlank()) {
                podId = "world-player-local";
            }

            Map<WorldId, Set<String>> chunksOfWorlds = new HashMap<>();
            for (PlayerSession session : sessionManager.getAllSessions().values()) {
                if (!session.isAuthenticated() || session.getWorldId() == null) {
                    continue;
                }
                chunksOfWorlds
                        .computeIfAbsent(session.getWorldId(), worldId -> new HashSet<>())
                        .addAll(session.getRegisteredChunks());
            }

            for (Map.Entry<WorldId, Set<String>> entry : chunksOfWorlds.entrySet()) {
                publishChunks(podId, entry.getKey(), entry.getValue());
            }
        } catch (Exception e) {
            log.error("Failed to publish chunk list", e);
        }
    }

    private void publishChunks(String podId, WorldId worldId, Set<String> chunkKeys) {
        ArrayNode chunksArray = objectMapper.createArrayNode();
        for (String chunkKey : chunkKeys) {
            try {
                String[] parts = chunkKey.split(":");
                if (parts.length == 2) {
                    ObjectNode chunkNode = objectMapper.createObjectNode();
                    chunkNode.put("cx", Integer.parseInt(parts[0]));
                    chunkNode.put("cz", Integer.parseInt(parts[1]));
                    chunksArray.add(chunkNode);
                }
            } catch (NumberFormatException e) {
                log.warn("Invalid chunk key format: {}", chunkKey);
            }
        }

        ObjectNode message = objectMapper.createObjectNode();
        message.put("podId", podId);
        message.put("timestamp", System.currentTimeMillis());
        message.set("chunks", chunksArray);
        redisMessaging.publish(worldId.getId(), "c.full", objectMapper.writeValueAsString(message));

        log.debug("Published chunk list: podId={}, world={}, unique chunks={}", podId, worldId, chunkKeys.size());
    }
}
