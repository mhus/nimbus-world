package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Area;
import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.generated.types.Vector3Int;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;

class WHexGridEntryPointTest {

    private final WHexGridRepository repository = mock(WHexGridRepository.class);
    private final WHexGridService service = new WHexGridService(repository, mock(MongoTemplate.class));

    @Test
    void onlyHexesWithAPlaceToArriveAreFound() {
        WHexGrid arrival =
                hex(Area.builder().position(Vector3Int.builder().build()).build());
        when(repository.findByWorldIdAndEnabled("ymir:Mist", true))
                .thenReturn(List.of(arrival, hex(null), hex(Area.builder().build()), new WHexGrid()));

        assertThat(service.findWithEntryPoint("ymir:Mist")).containsExactly(arrival);
    }

    private static WHexGrid hex(Area entryPoint) {
        return WHexGrid.builder()
                .publicData(HexGrid.builder().entryPoint(entryPoint).build())
                .build();
    }
}
