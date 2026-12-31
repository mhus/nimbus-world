package de.mhus.nimbus.world.life.redis;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.TerrainService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Entities walk on the changed ground as soon as a chunk is rendered again. */
@Service
@RequiredArgsConstructor
public class ChunkUpdateListener {

    private static final String CHANNEL = "c.update";

    private final WorldRedisMessagingService redisMessaging;
    private final TerrainService terrainService;
    private final ObjectMapper objectMapper;

    @PostConstruct
    void initialize() {
        redisMessaging.subscribeToAllWorlds(CHANNEL, this::handleChunkUpdate);
    }

    void handleChunkUpdate(String topic, String message) {
        String worldId = topic.substring("world:".length(), topic.lastIndexOf(":" + CHANNEL));
        terrainService.forgetChunk(
                WorldId.unchecked(worldId),
                objectMapper.readTree(message).get("chunkKey").asText());
    }
}
