package de.mhus.nimbus.world.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.scrawl.ScriptActionDefinition;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.engine.EngineMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EffectTriggerPublisherTest {

    private final WorldRedisMessagingService redisMessaging = mock(WorldRedisMessagingService.class);
    private final EngineMapper engineMapper = new EngineMapper();
    private final EffectTriggerPublisher publisher = new EffectTriggerPublisher(redisMessaging, engineMapper);

    private static EffectTriggerPublisher.Subject subject(String entityId, double x, double z) {
        return new EffectTriggerPublisher.Subject(
                entityId, Vector3.builder().x(x).y(64.0).z(z).build());
    }

    @Test
    void publishEffect_sendsScriptWithSubjectsToTheChunksOfBothEnds() {
        ScriptActionDefinition effect = ScriptActionDefinition.builder()
                .scriptId("n:scrawl/weapon_beam.scrawl.json")
                .parameters(Map.of("color", "#ff0000"))
                .build();

        publisher.publishEffect("a:b", 16, effect, subject("mage", -1, 5), subject("@p:c", 20, 5), Map.of("hold", 0.8));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(redisMessaging).publish(eq("a:b"), eq("s.t"), json.capture());
        var message = engineMapper.readTree(json.getValue());
        assertThat(message.has("sessionId")).isFalse();
        assertThat(message.get("entityId").asText()).isEqualTo("mage");
        assertThat(message.get("chunks").toString()).contains("{\"cx\":-1,\"cz\":0}", "{\"cx\":1,\"cz\":0}");
        var parameters = message.get("effect").get("parameters");
        assertThat(parameters.get("color").asText()).isEqualTo("#ff0000");
        assertThat(parameters.get("hold").asDouble()).isEqualTo(0.8);
        assertThat(parameters.get("source").get("entityId").asText()).isEqualTo("mage");
        assertThat(parameters.get("target").get("position").get("x").asDouble()).isEqualTo(20);
    }

    @Test
    void publishEffect_withoutScript_sendsNothing() {
        publisher.publishEffect(
                "a:b",
                16,
                ScriptActionDefinition.builder().build(),
                subject("mage", 0, 0),
                subject("@p:c", 1, 1),
                Map.of());
        verify(redisMessaging, never()).publish(any(), any(), any());
    }
}
