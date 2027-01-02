package de.mhus.nimbus.world.shared.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.WDirtyChunk;
import de.mhus.nimbus.world.shared.layer.WDirtyChunkService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerOverlayService;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WChunkService.ChunkVersion;
import de.mhus.nimbus.world.shared.world.WEpochMeta;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class ChunkUpdateServiceTest {

    private static final String WORLD = "earth:town";
    private static final String CHUNK = "-4:-1";

    @Mock
    private WDirtyChunkService dirtyChunkService;

    @Mock
    private WLayerOverlayService overlayService;

    @Mock
    private WLayerService layerService;

    @Mock
    private WChunkService chunkService;

    @Mock
    private WWorldService worldService;

    @Mock
    private WorldRedisMessagingService redisMessaging;

    @Mock
    private WorldRedisLockService lockService;

    private ChunkUpdateService service;

    @BeforeEach
    void setUp() {
        service = new ChunkUpdateService(
                dirtyChunkService,
                overlayService,
                layerService,
                chunkService,
                worldService,
                redisMessaging,
                lockService,
                new ObjectMapper());
        WWorld world = new WWorld();
        world.setEpoches(List.of(epoch(0), epoch(1), epoch(2)));
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        lenient()
                .when(layerService.getLayersAffectingChunk(WORLD, CHUNK))
                .thenReturn(List.of(layer("ground", 0, 1, 2), layer("ruins", 2)));
    }

    @Test
    void rendersAllVersionsBeforeItReplacesTheOldOnes() {
        ChunkData today = new ChunkData();
        ChunkData ruins = new ChunkData();
        when(overlayService.generateChunk(eq(WORLD), eq(CHUNK), anyList(), eq(List.of(0, 1))))
                .thenReturn(Optional.of(today));
        when(overlayService.generateChunk(eq(WORLD), eq(CHUNK), anyList(), eq(List.of(2))))
                .thenReturn(Optional.of(ruins));

        assertThat(service.regenerateChunk(WORLD, CHUNK)).isTrue();

        var order = inOrder(overlayService, chunkService);
        order.verify(overlayService).generateChunk(eq(WORLD), eq(CHUNK), anyList(), eq(List.of(2)));
        order.verify(chunkService)
                .replaceChunkVersions(
                        any(WorldId.class),
                        eq(CHUNK),
                        eq(List.of(new ChunkVersion(today, List.of(0, 1)), new ChunkVersion(ruins, List.of(2)))));
        verify(chunkService, never()).deleteAllChunkVersions(any(), any());
    }

    @Test
    void epochsWithOtherHexesHaveTheirOwnChunk() {
        when(overlayService.findHexIds(any(), eq(CHUNK), eq(0))).thenReturn(List.of("hill"));
        when(overlayService.findHexIds(any(), eq(CHUNK), eq(1))).thenReturn(List.of("castle"));
        when(overlayService.findHexIds(any(), eq(CHUNK), eq(2))).thenReturn(List.of("castle"));
        when(overlayService.generateChunk(any(), any(), anyList(), any())).thenReturn(Optional.of(new ChunkData()));

        assertThat(service.regenerateChunk(WORLD, CHUNK)).isTrue();

        verify(overlayService).generateChunk(eq(WORLD), eq(CHUNK), anyList(), eq(List.of(0)));
        verify(overlayService).generateChunk(eq(WORLD), eq(CHUNK), anyList(), eq(List.of(1)));
        verify(overlayService).generateChunk(eq(WORLD), eq(CHUNK), anyList(), eq(List.of(2)));
    }

    @Test
    void keepsTheOldVersionsIfRenderingFails() {
        when(overlayService.generateChunk(any(), any(), anyList(), any()))
                .thenThrow(new IllegalStateException("broken"));

        assertThat(service.regenerateChunk(WORLD, CHUNK)).isFalse();

        verify(chunkService, never()).replaceChunkVersions(any(), any(), any());
        verify(chunkService, never()).deleteAllChunkVersions(any(), any());
    }

    @Test
    void clearsTheMarkerItHasReadBeforeTheRendering() {
        WDirtyChunk marker = WDirtyChunk.builder()
                .id("m1")
                .worldId(WORLD)
                .chunkKey(CHUNK)
                .mark("first")
                .build();
        when(lockService.acquireLock(WORLD)).thenReturn("token");
        when(dirtyChunkService.getDirtyChunks(WORLD, 10)).thenReturn(List.of(marker));
        when(overlayService.generateChunk(any(), any(), anyList(), any())).thenReturn(Optional.of(new ChunkData()));

        assertThat(service.processDirtyChunks(WORLD, 10)).isEqualTo(1);

        verify(dirtyChunkService).clearDirtyChunk(marker);
    }

    private static WEpochMeta epoch(int epoch) {
        WEpochMeta meta = new WEpochMeta();
        meta.setEpoch(epoch);
        return meta;
    }

    private static WLayer layer(String name, Integer... epoches) {
        return WLayer.builder()
                .worldId(WORLD)
                .name(name)
                .layerDataId(name + "-data")
                .epoches(List.of(epoches))
                .build();
    }
}
