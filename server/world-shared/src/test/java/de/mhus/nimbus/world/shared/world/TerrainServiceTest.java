package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TerrainServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("earth:town");

    /** The highest block of the ground, the highest one of the water, and where to swim. */
    @ParameterizedTest
    @CsvSource({"49, 50, -1", "48, 50, 49", "47, 50, 48", "46, 50, 48", "40, 50, 45", "50, -1, -1"})
    void swimsBetweenTheGroundAndTheSurface(int ground, int water, int expected) {
        ChunksCache cache = mock(ChunksCache.class);
        when(cache.getHeightDataAt(1, 2)).thenReturn(new HeightDataDto(ground, water, null));
        TerrainService service = spy(new TerrainService(null, null));
        doReturn(cache).when(service).getChunksCache(WORLD, 0);

        assertThat(service.getWaterPosition(WORLD, 1, 2, 0)).isEqualTo(expected);
    }

    @Test
    void groundIsThatOfTheEpochAndFollowsItsChanges() {
        WorldInfo info = new WorldInfo();
        info.setChunkSize(32);
        WWorld world = new WWorld();
        world.setWorldId(WORLD.getId());
        world.setPublicData(info);
        WWorldService worldService = mock(WWorldService.class);
        when(worldService.getByWorldId(WORLD.getId())).thenReturn(Optional.of(world));
        WChunkService chunkService = mock(WChunkService.class);
        when(chunkService.loadChunkData(WORLD, "0:0", false, 0)).thenReturn(ground(60));
        when(chunkService.loadChunkData(WORLD, "0:0", false, 1)).thenReturn(ground(70));
        TerrainService service = new TerrainService(chunkService, worldService);
        WorldId instance = WorldId.unchecked("earth:town::abc");

        assertThat(service.getGroundHeight(instance, 1, 2, 128, false, 0)).isEqualTo(61);
        // The story of the instance goes on
        assertThat(service.getGroundHeight(instance, 1, 2, 128, false, 1)).isEqualTo(71);

        when(chunkService.loadChunkData(WORLD, "0:0", false, 1)).thenReturn(ground(65));
        assertThat(service.getGroundHeight(instance, 1, 2, 128, false, 1)).isEqualTo(71);
        service.forgetChunk(WORLD, "0:0");
        assertThat(service.getGroundHeight(instance, 1, 2, 128, false, 1)).isEqualTo(66);
    }

    private static Optional<ChunkData> ground(int level) {
        ChunkData chunk = new ChunkData();
        chunk.setHeightData(Map.of("1,2", new int[] {level, -1}));
        return Optional.of(chunk);
    }
}
