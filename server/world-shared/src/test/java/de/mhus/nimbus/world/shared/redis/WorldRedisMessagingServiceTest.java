package de.mhus.nimbus.world.shared.redis;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

class WorldRedisMessagingServiceTest {

    @Test
    void publishAndSubscribe() {
        StringRedisTemplate template = Mockito.mock(StringRedisTemplate.class);
        RedisMessageListenerContainer container = Mockito.mock(RedisMessageListenerContainer.class);
        WorldRedisMessagingService svc = new WorldRedisMessagingService(template, container);
        AtomicReference<String> received = new AtomicReference<>();
        svc.subscribe("r1:w1", "updates", (topic, msg) -> received.set(topic + ";" + msg));
        Mockito.verify(container)
                .addMessageListener(any(MessageListener.class), eq(ChannelTopic.of("world:r1:w1:::updates")));
        svc.publish("r1:w1", "updates", "hello");
        Mockito.verify(template).convertAndSend("world:r1:w1:::updates", "hello");
        // simulate callback
        // We won't invoke the real adapter; just assert subscription metadata
        assertNull(received.get()); // handler not called because we didn't trigger container
        svc.unsubscribe("r1:w1", "updates");
        Mockito.verify(container)
                .removeMessageListener(any(MessageListener.class), eq(ChannelTopic.of("world:r1:w1:::updates")));
    }

    @Test
    void whatHappensInAnInstanceStaysInIt() {
        StringRedisTemplate template = Mockito.mock(StringRedisTemplate.class);
        RedisMessageListenerContainer container = Mockito.mock(RedisMessageListenerContainer.class);
        WorldRedisMessagingService svc = new WorldRedisMessagingService(template, container);

        svc.subscribe("r1:w1::i-a", "v.d.e", (topic, msg) -> {});
        svc.subscribe("r1:w1::i-b", "v.d.e", (topic, msg) -> {});
        svc.publish("r1:w1::i-b", "v.d.e", "attack");

        Mockito.verify(container)
                .addMessageListener(any(MessageListener.class), eq(ChannelTopic.of("world:r1:w1::i-a:v.d.e")));
        Mockito.verify(container)
                .addMessageListener(any(MessageListener.class), eq(ChannelTopic.of("world:r1:w1::i-b:v.d.e")));
        Mockito.verify(template).convertAndSend("world:r1:w1::i-b:v.d.e", "attack");
    }

    @Test
    void severalServicesHearTheSameChannelOfAllWorlds() {
        RedisMessageListenerContainer container = Mockito.mock(RedisMessageListenerContainer.class);
        WorldRedisMessagingService svc =
                new WorldRedisMessagingService(Mockito.mock(StringRedisTemplate.class), container);

        svc.subscribeToAllWorlds("epoch.switch", (topic, msg) -> {});
        svc.subscribeToAllWorlds("epoch.switch", (topic, msg) -> {});

        Mockito.verify(container, Mockito.times(2))
                .addMessageListener(any(MessageListener.class), eq(PatternTopic.of("world:*:epoch.switch")));
    }

    @Test
    void changesOfWorldDataReachAllInstances() {
        StringRedisTemplate template = Mockito.mock(StringRedisTemplate.class);
        WorldRedisMessagingService svc =
                new WorldRedisMessagingService(template, Mockito.mock(RedisMessageListenerContainer.class));

        svc.publish("r1:w1::e-0", "b.u", "blocks");

        Mockito.verify(template).convertAndSend("world:r1:w1:::b.u", "blocks");
    }
}
