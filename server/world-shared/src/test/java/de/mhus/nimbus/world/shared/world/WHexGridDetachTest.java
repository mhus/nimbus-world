package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.generated.types.HexVector2;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

@ExtendWith(MockitoExtension.class)
class WHexGridDetachTest {

    private static final String WORLD = "ymir:Mist";
    private static final HexVector2 HILL = HexVector2.builder().q(1).r(0).build();

    @Mock
    private WHexGridRepository repository;

    @Mock
    private MongoTemplate mongoTemplate;

    private WHexGridService service;

    @BeforeEach
    void setUp() {
        service = new WHexGridService(repository, mongoTemplate);
    }

    @Test
    void laterEpochsGetACopy() {
        WHexGrid hex = hex(0, 1, 2);
        when(repository.findByWorldIdAndPositionAndEpochesContaining(WORLD, "1;0", 1))
                .thenReturn(Optional.of(hex));
        when(repository.findAllByWorldIdAndPosition(WORLD, "1;0")).thenReturn(List.of(hex));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));

        WHexGrid copy = service.detach(WORLD, HILL, 1);

        assertThat(copy).isNotSameAs(hex);
        assertThat(copy.getId()).isNull();
        assertThat(copy.getEpoches()).containsExactly(1, 2);
        assertThat(copy.getParameters()).containsEntry("g_builder", "hills");
        assertThat(hex.getEpoches()).containsExactly(0);
    }

    @Test
    void keepsAHexNoEarlierEpochUses() {
        WHexGrid hex = hex(1, 2);
        when(repository.findByWorldIdAndPositionAndEpochesContaining(WORLD, "1;0", 1))
                .thenReturn(Optional.of(hex));

        assertThat(service.detach(WORLD, HILL, 1)).isSameAs(hex);
        verify(repository, never()).save(any());
    }

    @Test
    void refusesAnUnknownHex() {
        when(repository.findByWorldIdAndPositionAndEpochesContaining(WORLD, "1;0", 3))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.detach(WORLD, HILL, 3))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1;0");
    }

    private static WHexGrid hex(Integer... epochs) {
        return WHexGrid.builder()
                .id("hill")
                .worldId(WORLD)
                .position("1;0")
                .publicData(HexGrid.builder().position(HILL).build())
                .parameters(Map.of("g_builder", "hills"))
                .epoches(new ArrayList<>(List.of(epochs)))
                .enabled(true)
                .build();
    }
}
