package de.mhus.nimbus.world.shared.redis;

import de.mhus.nimbus.generated.scrawl.ScriptActionDefinition;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.engine.EngineMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Publisher for effects that start on the server, e.g. the weapon of an NPC.
 * World-player sends them to the clients the same way as effects of players.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EffectTriggerPublisher {

    private static final String CHANNEL = "s.t";

    private final WorldRedisMessagingService redisMessaging;
    private final EngineMapper engineMapper;

    /** One end of an effect: an entity and the position of its feet */
    public record Subject(String entityId, Vector3 position) {}

    /**
     * Play the effect of an item from the source to the target.
     *
     * @param effect     Effect of the item (Item.onUseEffect)
     * @param parameters Parameters in addition to the ones of the effect, may be empty
     */
    public void publishEffect(
            String worldId,
            int chunkSize,
            ScriptActionDefinition effect,
            Subject source,
            Subject target,
            Map<String, Object> parameters) {
        if (effect == null || (StringUtils.isBlank(effect.getScriptId()) && effect.getScript() == null)) return;

        try {
            Map<String, Object> allParameters = new LinkedHashMap<>(parameters);
            if (effect.getParameters() != null) {
                allParameters.putAll(effect.getParameters());
            }
            allParameters.put("source", source);
            allParameters.put("target", target);
            allParameters.put("targets", List.of(target));

            EffectTriggerMessage message = EffectTriggerMessage.builder()
                    .worldId(worldId)
                    .entityId(source.entityId())
                    .effectId("effect_" + UUID.randomUUID())
                    .chunks(Stream.of(source, target)
                            .map(subject -> toChunk(subject.position(), chunkSize))
                            .collect(Collectors.toSet()))
                    .effect(ScriptActionDefinition.builder()
                            .scriptId(effect.getScriptId())
                            .script(effect.getScript())
                            .parameters(allParameters)
                            .build())
                    .build();

            redisMessaging.publish(worldId, CHANNEL, engineMapper.writeValueAsString(message));
        } catch (Exception e) {
            log.error("Failed to publish effect of {} in world {}", source.entityId(), worldId, e);
        }
    }

    private EffectTriggerMessage.Chunk toChunk(Vector3 position, int chunkSize) {
        return new EffectTriggerMessage.Chunk(
                (int) Math.floor(position.getX() / chunkSize), (int) Math.floor(position.getZ() / chunkSize));
    }
}
