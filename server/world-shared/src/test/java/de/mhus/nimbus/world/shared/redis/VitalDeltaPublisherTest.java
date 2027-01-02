package de.mhus.nimbus.world.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.gameplay.AreaTiming;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class VitalDeltaPublisherTest {

    private static final VitalDeltaBroadcastMessage ATTACK = VitalDeltaBroadcastMessage.builder()
            .worldId("a:b")
            .sourceEntityId("mage")
            .center(Vector3.builder().x(1.0).y(64.0).z(2.0).build())
            .radius(3)
            .build();

    private final WorldRedisMessagingService redis = mock(WorldRedisMessagingService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final VitalDeltaPublisher publisher = new VitalDeltaPublisher(redis, mapper);

    @Test
    void withoutDelay_strikesAtOnce() {
        publisher.publishAreaAttack(ATTACK, AreaTiming.AT_ONCE, true, false);

        var message = published(0);
        assertThat(message.getRadius()).isEqualTo(3);
        assertThat(message.isSureHit()).isFalse();
        verify(redis, never()).publish(any(), eq("v.d.e"), anyString());
    }

    @Test
    void announcedAttack_strikesLaterAndSparesTheEdge() {
        publisher.publishAreaAttack(ATTACK, new AreaTiming(0.1, 0, 0.5), true, false);

        verify(redis, never()).publish(any(), anyString(), anyString());
        var message = published(5000);
        assertThat(message.getType()).isEqualTo(VitalDeltaBroadcastMessage.TYPE_AREA_ATTACK);
        assertThat(message.getRadius()).isLessThan(3).isGreaterThan(2.5);
        assertThat(message.isSureHit()).isTrue();
    }

    @Test
    void lastingArea_strikesAgainAndCanBeLeftAfterTheFirstStrike() {
        publisher.publishAreaAttack(ATTACK, new AreaTiming(0, 0.9, 0.3), true, false);

        assertThat(published(0).isSureHit()).isFalse();

        var json = ArgumentCaptor.forClass(String.class);
        verify(redis, timeout(5000).times(3)).publish(eq("a:b"), eq("v.d.p"), json.capture());
        assertThat(json.getAllValues())
                .extracting(value -> mapper.readValue(value, VitalDeltaBroadcastMessage.class)
                        .isSureHit())
                .containsExactly(false, true, true);
    }

    private VitalDeltaBroadcastMessage published(int timeoutMs) {
        var json = ArgumentCaptor.forClass(String.class);
        verify(redis, timeout(Math.max(1, timeoutMs))).publish(eq("a:b"), eq("v.d.p"), json.capture());
        return mapper.readValue(json.getValue(), VitalDeltaBroadcastMessage.class);
    }
}
