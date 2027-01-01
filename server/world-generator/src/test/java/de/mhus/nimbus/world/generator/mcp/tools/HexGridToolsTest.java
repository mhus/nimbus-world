package de.mhus.nimbus.world.generator.mcp.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HexGridToolsTest {

    private static final Vector3Int GATE =
            Vector3Int.builder().x(206).y(79).z(2).build();

    private final WHexGridService service = mock(WHexGridService.class);
    private final HexGridTools tools = new HexGridTools(service);
    private final WHexGrid hex = WHexGrid.builder()
            .id("h1")
            .publicData(HexGrid.builder().title("Burg").build())
            .build();

    @BeforeEach
    void updateTheHex() {
        when(service.updateById(eq("h1"), any())).thenAnswer(call -> {
            call.<Consumer<WHexGrid>>getArgument(1).accept(hex);
            return Optional.of(hex);
        });
    }

    @Test
    void entryPointIsOneBlock() {
        update(GATE);

        var entryPoint = hex.getPublicData().getEntryPoint();
        assertThat(entryPoint.getPosition()).isEqualTo(GATE);
        assertThat(entryPoint.getSize())
                .isEqualTo(Vector3Int.builder().x(1).y(1).z(1).build());
        assertThat(hex.getPublicData().getTitle()).isEqualTo("Burg");
    }

    @Test
    void entryPointIsKeptIfOmitted() {
        update(GATE);
        update(null);

        assertThat(hex.getPublicData().getEntryPoint().getPosition()).isEqualTo(GATE);
    }

    private void update(Vector3Int entryPoint) {
        tools.updateHexGrid("ymir:Rabenbucht", 1, 0, "h1", null, null, null, null, null, null, null, entryPoint);
    }
}
