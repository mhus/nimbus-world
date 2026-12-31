package de.mhus.nimbus.world.life.scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.config.WorldLifeSettings;
import de.mhus.nimbus.world.life.service.LifePodRegistrationService;
import de.mhus.nimbus.world.life.service.MultiWorldChunkService;
import de.mhus.nimbus.world.life.service.WorldDiscoveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChunkTTLCleanupTaskTest {

    private static final String WORLD = "earth:town::abc";

    private final MultiWorldChunkService chunks = new MultiWorldChunkService();
    private final WorldDiscoveryService worlds = new WorldDiscoveryService();
    private final LifePodRegistrationService pods = mock(LifePodRegistrationService.class);
    private final WorldLifeSettings settings = mock(WorldLifeSettings.class);
    private final ChunkTTLCleanupTask task = new ChunkTTLCleanupTask(chunks, worlds, pods, settings);

    @BeforeEach
    void setUp() {
        worlds.registerDynamicWorld(WORLD);
        chunks.getChunkAliveService(WorldId.unchecked(WORLD));
    }

    @Test
    void aWorldAPlayerIsLoadingStaysActive() {
        when(settings.getChunkTtlMs()).thenReturn(300_000L);

        task.cleanupStaleChunks();

        assertThat(worlds.isWorldKnown(WORLD)).isTrue();
        verify(pods, never()).unregisterForWorld(any());
    }

    @Test
    void aWorldWithoutChunksIsRemovedLater() {
        when(settings.getChunkTtlMs()).thenReturn(0L);

        task.cleanupStaleChunks();

        assertThat(worlds.isWorldKnown(WORLD)).isFalse();
        verify(pods).unregisterForWorld(WORLD);
    }
}
