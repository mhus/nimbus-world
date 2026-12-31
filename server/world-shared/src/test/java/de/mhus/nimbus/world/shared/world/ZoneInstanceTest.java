package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.job.WJobService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import tools.jackson.databind.ObjectMapper;

/** A world and its zones are one instance. */
@ExtendWith(MockitoExtension.class)
class ZoneInstanceTest {

    private static final String MAIN = "ymir:Mist";
    private static final String ZONE = "ymir:Mist:cave";
    private static final String INSTANCE = "ymir:Mist::abc";
    private static final String IN_ZONE = "ymir:Mist:cave:abc";
    private static final String PLAYER = "@me:hero";

    @Mock
    private WWorldInstanceRepository repository;

    @Mock
    private WWorldService worldService;

    @Mock
    private WJobService jobService;

    @Mock
    private WWorldInstanceListener listener;

    @Mock
    private InstanceIdGenerator idGenerator;

    private WWorldInstanceService service;
    private final WWorldInstance instance =
            WWorldInstance.builder().instanceId(INSTANCE).worldId(MAIN).epoch(2).build();

    @BeforeEach
    void setUp() {
        service = new WWorldInstanceService(
                repository,
                mock(MongoTemplate.class),
                worldService,
                Optional.of(jobService),
                List.of(listener),
                mock(WorldRedisMessagingService.class),
                idGenerator,
                new ObjectMapper());
        lenient().when(repository.findByInstanceId(INSTANCE)).thenReturn(Optional.of(instance));
        lenient()
                .when(worldService.findZonesForMainWorld(MAIN))
                .thenReturn(List.of(WWorld.builder().worldId(ZONE).build()));
    }

    @Test
    void theZoneIsAnotherAddressOfTheInstance() {
        assertThat(service.findByInstanceIdWithValidation(IN_ZONE)).containsSame(instance);
        assertThat(instance.addressIn(WorldId.unchecked(ZONE)).getId()).isEqualTo(IN_ZONE);
        assertThat(instance.addressIn(WorldId.unchecked(MAIN)).getId()).isEqualTo(INSTANCE);
    }

    @Test
    void whoStartsInAZoneGetsAnInstanceOfTheMainWorld() {
        when(worldService.getByWorldId(ZONE))
                .thenReturn(Optional.of(WWorld.builder().worldId(ZONE).build()));
        when(idGenerator.generate()).thenReturn("new");

        WWorldInstance created = service.createInstanceForPlayer(ZONE, "Cave", PLAYER, "Hero");

        assertThat(created.getInstanceId()).isEqualTo("ymir:Mist::new");
        assertThat(created.getWorldId()).isEqualTo(MAIN);
    }

    @Test
    void theInstanceIsDeletedWhenTheLastPlayerLeavesFromAZone() {
        instance.addActivePlayer(PLAYER);

        assertThat(service.removePlayerAndDeleteIfEmpty(IN_ZONE, PLAYER)).isTrue();

        verify(jobService)
                .createJob(
                        eq(MAIN),
                        anyString(),
                        anyString(),
                        eq("delete-world-instance"),
                        eq(Map.of("instanceWorldId", INSTANCE)));
    }

    @Test
    void theDataOfTheZonesIsDeletedWithTheInstance() {
        service.delete(INSTANCE);

        ArgumentCaptor<WorldInstanceEvent> event = ArgumentCaptor.forClass(WorldInstanceEvent.class);
        verify(listener).worldInstanceDeleted(event.capture());
        assertThat(event.getValue().getWorldIds()).containsExactly(INSTANCE, IN_ZONE);
    }

    @Test
    void anEpochSwitchConcernsTheZones() {
        EpochSwitchMessage message = new EpochSwitchMessage(1, INSTANCE);

        assertThat(message.concerns(WorldId.unchecked(IN_ZONE))).isTrue();
        assertThat(message.concerns(WorldId.unchecked(INSTANCE))).isTrue();
        assertThat(message.concerns(WorldId.unchecked("ymir:Mist:cave:other"))).isFalse();
        assertThat(message.concerns(WorldId.unchecked(ZONE))).isFalse();
    }

    @Test
    void aZoneHasTheStatesOfItsInstance() {
        WProgressService progressService = mock(WProgressService.class);
        WLogicStateService stateService = mock(WLogicStateService.class);
        when(stateService.findDefaults(MAIN)).thenReturn(Map.of("quest", Map.of("stage", "new")));
        when(progressService.findByWorldIdAndPlayerIdAndTypeAndQuest(eq(INSTANCE), any(), any(), any()))
                .thenReturn(Optional.of(WProgress.builder()
                        .progressData(Map.of("quest", Map.of("stage", "found")))
                        .build()));

        assertThat(new LogicConditionService(progressService, mock(WLogicRuleService.class), stateService)
                        .loadState(IN_ZONE))
                .isEqualTo(Map.of("quest", Map.of("stage", "found")));
    }
}
