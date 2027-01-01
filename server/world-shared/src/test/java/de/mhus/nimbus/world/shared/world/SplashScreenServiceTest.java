package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SplashScreenServiceTest {

    private static final WorldId TOWN = WorldId.unchecked("earth:town");
    private static final SplashScreen VILLAGE = new SplashScreen("r:screens/village.png", "r:audio/wind.ogg");
    private static final SplashScreen CASTLE = new SplashScreen("r:screens/castle.png", null);
    private static final SplashScreen CAVE = new SplashScreen("r:screens/cave.png", null);

    @Mock
    private WWorldService worldService;

    @Mock
    private SAssetService assetService;

    @InjectMocks
    private SplashScreenService service;

    private final WWorld town = world("earth:town");
    private final WWorld cave = world("earth:town:cave");

    @BeforeEach
    void setUp() {
        lenient().when(worldService.getByWorldId(TOWN)).thenReturn(Optional.of(town));
        lenient().when(worldService.updateWorld(eq(TOWN), any())).thenAnswer(call -> {
            call.<Consumer<WWorld>>getArgument(1).accept(town);
            return Optional.of(town);
        });
        lenient().when(assetService.findByPath(any(), any())).thenReturn(Optional.of(new SAsset()));
    }

    @Test
    void theEpochGoesBeforeTheWorld() {
        service.save(TOWN, null, VILLAGE);
        service.save(TOWN, 1, CASTLE);

        assertThat(service.resolve(town, 0)).isEqualTo(VILLAGE);
        // The sound belongs to the picture of the world, so it is not played with the castle
        assertThat(service.resolve(town, 1)).isEqualTo(CASTLE);
    }

    @Test
    void aZoneShowsItsOwnOrThatOfTheMainWorld() {
        cave.setWorldId("earth:town:cave:abc");
        service.save(TOWN, 1, CASTLE);
        // As a zone is loaded
        cave.setEpoches(town.getEpoches());
        assertThat(service.resolve(cave, 0)).isEqualTo(SplashScreen.NONE);
        assertThat(service.resolve(cave, 1)).isEqualTo(CASTLE);

        cave.getPublicData().setSplashScreen(CAVE.image());
        assertThat(service.resolve(cave, 1)).isEqualTo(CAVE);
    }

    @Test
    void withoutAPictureItIsRemoved() {
        service.save(TOWN, null, VILLAGE);

        service.save(TOWN, null, new SplashScreen(" ", "r:audio/wind.ogg"));

        assertThat(town.getPublicData().getSplashScreen()).isNull();
        assertThat(town.getPublicData().getSplashScreenAudio()).isNull();
    }

    @Test
    void refusesMissingAssetsAndEpochs() {
        lenient().when(assetService.findByPath(TOWN, CAVE.image())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.save(TOWN, null, CAVE)).hasMessage("Asset not found: r:screens/cave.png");
        verify(worldService, never()).updateWorld(any(), any());
        assertThatThrownBy(() -> service.save(WorldId.unchecked("earth:town:cave"), 1, CASTLE))
                .hasMessageContaining("one splash screen for all epochs");
        assertThatThrownBy(() -> service.save(TOWN, 7, CASTLE)).hasMessageContaining("Epoch 7 does not exist");
    }

    private static WWorld world(String worldId) {
        WWorld world = new WWorld();
        world.setWorldId(worldId);
        world.setPublicData(new WorldInfo());
        world.setEpoches(List.of(
                WEpochMeta.builder().epoch(0).build(),
                WEpochMeta.builder().epoch(1).build()));
        return world;
    }
}
