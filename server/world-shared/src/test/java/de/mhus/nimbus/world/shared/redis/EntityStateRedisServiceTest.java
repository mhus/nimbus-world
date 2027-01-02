package de.mhus.nimbus.world.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

class EntityStateRedisServiceTest {

    private static final String WORLD = "earth:town";

    private final Map<Object, Object> hash = new HashMap<>();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final EntityStateRedisService service = new EntityStateRedisService(redis, new ObjectMapper());

    @BeforeEach
    void setUp() {
        HashOperations<String, Object, Object> operations = mock();
        when(redis.opsForHash()).thenReturn(operations);
        when(operations.entries(any())).thenReturn(hash);
        doAnswer(call -> {
                    hash.putAll(call.getArgument(1));
                    return null;
                })
                .when(operations)
                .putAll(any(), any());
    }

    @Test
    void remembersSinceWhenAnEntityIsDead() {
        long before = System.currentTimeMillis();

        service.updateState(WORLD, "fox", EntityStateRedisService.LIFECYCLE_DEAD, 0, 10);

        var death = service.findDeath(WORLD, "fox").orElseThrow();
        assertThat(death.gone()).isFalse();
        assertThat(death.since()).isBetween(before, System.currentTimeMillis());

        service.setLifecycle(WORLD, "fox", EntityStateRedisService.LIFECYCLE_GONE);

        assertThat(service.findDeath(WORLD, "fox").orElseThrow().gone()).isTrue();
    }

    @Test
    void theLivingHaveNoDeath() {
        assertThat(service.findDeath(WORLD, "fox")).isEmpty();

        service.updateState(WORLD, "fox", EntityStateRedisService.LIFECYCLE_ALIVE, 10, 10);

        assertThat(service.findDeath(WORLD, "fox")).isEmpty();
    }

    @Test
    void aDeathWithoutATimeBeginsNow() {
        hash.put("lifecycle", EntityStateRedisService.LIFECYCLE_DEAD);

        assertThat(service.findDeath(WORLD, "fox").orElseThrow().since())
                .isCloseTo(System.currentTimeMillis(), org.assertj.core.data.Offset.offset(5_000L));
    }
}
