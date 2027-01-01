package de.mhus.nimbus.world.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Area;
import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.generated.types.WorldInfoEntryPointDTO;
import de.mhus.nimbus.world.shared.dto.TravelPlace;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WProgress;
import de.mhus.nimbus.world.shared.world.WProgressService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FastTravelServiceTest {

    private static final String WORLD = "earth:town::abc";
    private static final String PLAYER = "@user:hero";
    private static final int EPOCH = 1;

    private final WWorldService worldService = mock(WWorldService.class);
    private final WHexGridService hexGridService = mock(WHexGridService.class);
    private final HexSettingsService hexSettingsService = mock(HexSettingsService.class);
    private final WProgressService progressService = mock(WProgressService.class);
    private final SessionCommandService sessionCommandService = mock(SessionCommandService.class);
    private final FastTravelService service = new FastTravelService(
            worldService, hexGridService, hexSettingsService, progressService, sessionCommandService);

    @BeforeEach
    void worldWithTwoExploredHexes() {
        WWorld world = mock(WWorld.class);
        when(world.getPublicData())
                .thenReturn(WorldInfo.builder()
                        .entryPoint(WorldInfoEntryPointDTO.builder()
                                .area(area(0, 60, 0, 0))
                                .build())
                        .build());
        when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
        when(progressService.findByWorldIdAndPlayerIdAndType(WORLD, PLAYER, "EXPLORED_HEX"))
                .thenReturn(List.of(explored("1;0"), explored("-1;2")));
        WHexGrid castle = hex("1;0", area(200, 80, -10, 4));
        WHexGrid forest = hex("-1;2", null);
        when(hexGridService.findByWorldIdAndPositions(WORLD, List.of(position(1, 0), position(-1, 2)), EPOCH))
                .thenReturn(Map.of("1;0", castle, "-1;2", forest));
        when(hexSettingsService.findTitle(any())).thenReturn(Optional.of("The castle"));
    }

    @Test
    void theStartAndExploredHexesWithAnEntryPointAreOffered() {
        assertThat(service.places(WORLD, PLAYER, EPOCH))
                .extracting(TravelPlace::id, TravelPlace::title, TravelPlace::x, TravelPlace::z)
                .containsExactly(tuple("start", null, 0, 0), tuple("1;0", "The castle", 202, -8));
    }

    @Test
    void thePlayerArrivesAtTheEntryPoint() {
        assertThat(service.travel(WORLD, PLAYER, EPOCH, "start")).isTrue();

        verify(sessionCommandService)
                .sendToPlayerInWorld(WORLD, PLAYER, SessionCommandService.CMD_FAST_TRAVEL, List.of("0", "60", "0"));
    }

    @Test
    void otherPlacesAreRefused() {
        assertThat(service.travel(WORLD, PLAYER, EPOCH, "-1;2")).isFalse();
        assertThat(service.travel(WORLD, PLAYER, EPOCH, "5;5")).isFalse();

        verifyNoInteractions(sessionCommandService);
    }

    private static WProgress explored(String key) {
        return WProgress.builder().quest(key).build();
    }

    private static HexVector2 position(int q, int r) {
        return HexVector2.builder().q(q).r(r).build();
    }

    private static WHexGrid hex(String position, Area entryPoint) {
        WHexGrid hex = mock(WHexGrid.class);
        when(hex.getPosition()).thenReturn(position);
        when(hex.getPublicData())
                .thenReturn(HexGrid.builder().entryPoint(entryPoint).build());
        return hex;
    }

    private static Area area(int x, int y, int z, int size) {
        return Area.builder()
                .position(Vector3Int.builder().x(x).y(y).z(z).build())
                .size(Vector3Int.builder().x(size).y(1).z(size).build())
                .build();
    }
}
