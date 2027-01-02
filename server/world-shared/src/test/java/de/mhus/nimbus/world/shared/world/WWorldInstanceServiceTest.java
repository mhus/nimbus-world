package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.mongodb.client.result.UpdateResult;
import de.mhus.nimbus.world.shared.job.WJobService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import tools.jackson.databind.ObjectMapper;

class WWorldInstanceServiceTest {

    private static final String INSTANCE = "earth:town::abc";

    private final WWorldInstanceRepository repository = mock(WWorldInstanceRepository.class);
    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final WJobService jobService = mock(WJobService.class);
    private final WWorldInstanceService service = new WWorldInstanceService(
            repository,
            mongoTemplate,
            mock(WWorldService.class),
            Optional.of(jobService),
            List.of(),
            mock(WorldRedisMessagingService.class),
            mock(InstanceIdGenerator.class),
            new ObjectMapper());
    private final ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);

    @BeforeEach
    void setUp() {
        when(mongoTemplate.updateFirst(any(), any(Update.class), eq(WWorldInstance.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    }

    @Test
    void whoLeavesDoesNotTouchTheEpoch() {
        playersIn(InstanceDurationType.SEASONAL, "@a:a", "@b:b");

        assertThat(service.removePlayerAndDeleteIfEmpty(INSTANCE, "@a:a")).isTrue();

        verify(mongoTemplate).updateFirst(any(), update.capture(), eq(WWorldInstance.class));
        assertThat(update.getValue().getUpdateObject().get("$pull", Document.class))
                .containsEntry("activePlayers", "@a:a");
        assertThat(update.getValue().getUpdateObject().get("$set", Document.class))
                .containsOnlyKeys("lastAccessTime", "updatedAt");
        verify(repository, never()).save(any());
        verifyNoInteractions(jobService);
    }

    @Test
    void theLastOneOfAShortInstanceOnlySchedulesTheJob() {
        playersIn(InstanceDurationType.SHORT, "@a:a");

        assertThat(service.removePlayerAndDeleteIfEmpty(INSTANCE, "@a:a")).isTrue();

        verify(jobService).createJob(any(), any(), any(), any(), any());
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    void anEditorOnlyWritesWhatIsGiven() {
        service.update(
                INSTANCE,
                WWorldInstanceService.InstanceChange.builder().title("New").build());

        verify(mongoTemplate)
                .findAndModify(any(), update.capture(), any(FindAndModifyOptions.class), eq(WWorldInstance.class));
        assertThat(update.getValue().getUpdateObject().get("$set", Document.class))
                .containsOnlyKeys("title", "updatedAt");
    }

    private void playersIn(InstanceDurationType duration, String... players) {
        when(repository.findByInstanceId(INSTANCE))
                .thenReturn(Optional.of(WWorldInstance.builder()
                        .instanceId(INSTANCE)
                        .worldId("earth:town")
                        .durationType(duration)
                        .activePlayers(new ArrayList<>(List.of(players)))
                        .build()));
    }
}
