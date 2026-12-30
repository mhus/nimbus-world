package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.HeightDataDto;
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
        TerrainService service = spy(new TerrainService(null, null, null));
        doReturn(cache).when(service).getChunksCache(WORLD);

        assertThat(service.getWaterPosition(WORLD, 1, 2, 0)).isEqualTo(expected);
    }
}
