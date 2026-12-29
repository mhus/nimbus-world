package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GroundSurveyServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("ymir:Mist");
    private static final int EPOCH = 2;
    private static final int NO_GROUND = 128;

    @Mock
    private WChunkService chunkService;

    @Mock
    private WWorldService worldService;

    @InjectMocks
    private GroundSurveyService service;

    /** Column to ground and water level, everything else is flat at 60. */
    private final Map<String, int[]> special = new HashMap<>();

    private final List<Block> trees = List.of(Block.builder()
            .position(Vector3Int.builder().x(0).y(65).z(0).build())
            .blockTypeId("tree")
            .build());

    @BeforeEach
    void setUp() {
        WWorld world = mock(WWorld.class);
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        info.setStop(Vector3.builder().x(0).y(NO_GROUND).z(0).build());
        lenient().when(world.getPublicData()).thenReturn(info);
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        lenient()
                .when(chunkService.loadChunkData(any(), anyString(), eq(true), anyInt()))
                .thenAnswer(call -> Optional.of(chunk(call.getArgument(1))));
    }

    @Test
    void measuresGroundAndObstaclesAcrossChunks() {
        special.put("-1,0", new int[] {62, -1});
        special.put("-1,-1", new int[] {55, 60});
        special.put("0,-1", new int[] {NO_GROUND, -1});

        var survey = service.survey(WORLD, EPOCH, 0, 0, 3, 3, 0);

        assertThat(survey.spot()).isEqualTo(new GroundSurveyService.Spot(0, 0, 60, 55, 62, 9, 1, 1, 1));
        assertThat(survey.alternatives()).isEmpty();
        verify(chunkService).loadChunkData(WORLD, "-1:-1", true, EPOCH);
    }

    @Test
    void findsTheNearestFreeAndFlatPlace() {
        var survey = service.survey(WORLD, EPOCH, 0, 0, 3, 3, 8);

        assertThat(survey.spot().blockedColumns()).isEqualTo(1);
        assertThat(survey.alternatives()).hasSize(3).allSatisfy(spot -> {
            assertThat(spot.blockedColumns()).isZero();
            assertThat(Math.abs(spot.x()) + Math.abs(spot.z())).isEqualTo(4);
        });
    }

    @Test
    void refusesHugeAreas() {
        assertThatThrownBy(() -> service.survey(WORLD, EPOCH, 0, 0, 65, 1, 0)).hasMessageContaining("sizeX");
    }

    private ChunkData chunk(String key) {
        String[] parts = key.split(":");
        int startX = Integer.parseInt(parts[0]) * 16;
        int startZ = Integer.parseInt(parts[1]) * 16;
        Map<String, int[]> heights = new HashMap<>();
        for (int x = startX; x < startX + 16; x++) {
            for (int z = startZ; z < startZ + 16; z++) {
                heights.put(x + "," + z, special.getOrDefault(x + "," + z, new int[] {60, -1}));
            }
        }
        ChunkData data = new ChunkData();
        data.setHeightData(heights);
        data.setBlocks("0:0".equals(key) ? trees : List.of());
        return data;
    }
}
