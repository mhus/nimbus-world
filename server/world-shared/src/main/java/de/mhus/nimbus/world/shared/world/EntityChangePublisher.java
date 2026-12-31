package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Tells the simulation about entities that an editor created, changed or deleted, so that players see it at once. */
@Component
@RequiredArgsConstructor
public class EntityChangePublisher {

    private final WorldRedisMessagingService messagingService;
    private final ObjectMapper objectMapper;

    public void publish(String worldId, Collection<String> names) {
        if (!names.isEmpty()) {
            messagingService.publish(
                    worldId,
                    EntitiesChangedMessage.CHANNEL,
                    objectMapper.writeValueAsString(new EntitiesChangedMessage(List.copyOf(names))));
        }
    }
}
