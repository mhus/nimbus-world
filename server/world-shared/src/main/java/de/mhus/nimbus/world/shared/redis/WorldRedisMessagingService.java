package de.mhus.nimbus.world.shared.redis;

import de.mhus.nimbus.shared.types.WorldId;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class WorldRedisMessagingService {

    private final StringRedisTemplate redisTemplate;
    private final RedisMessageListenerContainer container;
    /**
     * Channels about the simulation of one instance: chunk registrations (c.r, c.full), entity interactions, attacks on
     * entities, pathways, status and ownership of entities. Entities have the same names in all instances of a world.
     */
    private static final Set<String> INSTANCE_CHANNELS =
            Set.of("c.r", "c.full", "e.int", "v.d.e", "e.p", "e.s.u", "e.o");

    private final Map<String, MessageListener> listeners = new ConcurrentHashMap<>();

    public void publish(String worldId, String channel, String message) {
        String t = topic(worldId, channel);
        redisTemplate.convertAndSend(t, message);
    }

    public void subscribe(String worldId, String channel, BiConsumer<String, String> handler) {
        String t = topic(worldId, channel);
        MessageListener listener = (msg, pattern) -> {
            try {
                String body = new String(msg.getBody(), StandardCharsets.UTF_8);
                handler.accept(t, body);
            } catch (Exception e) {
                log.warn("Failed to process redis message on {}: {}", t, e.getMessage(), e);
            }
        };
        // Atomic check-and-put so concurrent subscribers cannot both register a
        // listener (which would leak the loser and duplicate message delivery).
        if (listeners.putIfAbsent(t, listener) != null) return; // already subscribed
        container.addMessageListener(listener, ChannelTopic.of(t));
    }

    public void unsubscribe(String worldId, String channel) {
        String t = topic(worldId, channel);
        MessageListener listener = listeners.remove(t);
        if (listener != null) {
            container.removeMessageListener(listener, ChannelTopic.of(t));
        }
    }

    /**
     * Subscribe to all worlds for a specific channel using pattern matching.
     * Pattern: "world:*:channel"
     *
     * @param channel The channel name (e.g., "e.p", "u.m")
     * @param handler Handler that receives (topic, message)
     */
    public void subscribeToAllWorlds(String channel, BiConsumer<String, String> handler) {
        String pattern = "world:*:" + channel;

        MessageListener listener = (msg, patternBytes) -> {
            try {
                String topic = new String(msg.getChannel(), StandardCharsets.UTF_8);
                String body = new String(msg.getBody(), StandardCharsets.UTF_8);
                handler.accept(topic, body);
            } catch (Exception e) {
                log.warn("Failed to process redis message on pattern {}: {}", pattern, e.getMessage(), e);
            }
        };

        // Atomic check-and-put (see subscribe()).
        if (listeners.putIfAbsent(pattern, listener) != null) return; // already subscribed
        container.addMessageListener(listener, new org.springframework.data.redis.listener.PatternTopic(pattern));
        log.info("Subscribed to Redis pattern: {}", pattern);
    }

    /**
     * Unsubscribe from pattern subscription for all worlds.
     */
    public void unsubscribeFromAllWorlds(String channel) {
        String pattern = "world:*:" + channel;
        MessageListener listener = listeners.remove(pattern);
        if (listener != null) {
            container.removeMessageListener(
                    listener, new org.springframework.data.redis.listener.PatternTopic(pattern));
        }
    }

    // ===== Global (non-world-specific) channels =====

    /**
     * Publish to a global channel (not world-specific).
     * Topic format: "world:global:{channel}"
     */
    public void publishGlobal(String channel, String message) {
        String t = "world:global:" + channel;
        redisTemplate.convertAndSend(t, message);
    }

    /**
     * Subscribe to a global channel (not world-specific).
     * Topic format: "world:global:{channel}"
     */
    public void subscribeGlobal(String channel, BiConsumer<String, String> handler) {
        String t = "world:global:" + channel;
        MessageListener listener = (msg, pattern) -> {
            try {
                String body = new String(msg.getBody(), StandardCharsets.UTF_8);
                handler.accept(t, body);
            } catch (Exception e) {
                log.warn("Failed to process redis message on {}: {}", t, e.getMessage(), e);
            }
        };
        // Atomic check-and-put (see subscribe()).
        if (listeners.putIfAbsent(t, listener) != null) return;
        container.addMessageListener(listener, ChannelTopic.of(t));
        log.info("Subscribed to global Redis channel: {}", t);
    }

    /**
     * Changes of world data go to all instances of the world, what happens in an instance stays in it.
     */
    private String topic(String worldId, String channel) {
        WorldId id = WorldId.unchecked(worldId);
        return "world:" + (INSTANCE_CHANNELS.contains(channel) ? id.getFullId() : id.getFullBaseId()) + ":" + channel;
    }
}
