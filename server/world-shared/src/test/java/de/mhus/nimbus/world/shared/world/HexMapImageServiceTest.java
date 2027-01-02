package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.HexMapImageService.HexMapImage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HexMapImageServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("earth:town");
    private static final HexVector2 HEX = HexVector2.builder().q(-9).r(1).build();
    private static final Instant CREATED = Instant.parse("2026-12-31T10:00:00Z");
    private static final Instant READ = CREATED.minusSeconds(3);

    @Mock
    private SAssetService assetService;

    @Mock
    private WWorldService worldService;

    private HexMapImageService service;

    @BeforeEach
    void setUp() {
        service = new HexMapImageService(assetService, worldService);
        lenient().when(assetService.findByPath(any(), anyString())).thenReturn(Optional.empty());
        lenient().when(assetService.updateContentTime(any(), any())).thenAnswer(call -> {
            SAsset asset = call.getArgument(0);
            asset.setUpdatedAt(call.getArgument(1));
            return asset;
        });
        lenient()
                .when(worldService.getEpochOrder(anyString(), anyInt()))
                .thenReturn(List.of(
                        WEpochMeta.builder().epoch(2).parentEpoch(0).build(),
                        WEpochMeta.builder().epoch(0).build()));
    }

    @Test
    void anEpochInheritsTheMapButNotFromLaterOnes() {
        store("w:map/-9_1/0.png");
        store("w:map/-9_1/3.png");

        assertThat(service.find(WORLD, HEX, 2)).contains(new HexMapImage("w:map/-9_1/0.png", CREATED));
        assertThat(service.findGenerated(WORLD, HEX, 2)).isEmpty();
    }

    @Test
    void theOwnMapIsFirstAndOldImagesAreLast() {
        store("w:map/-9_1/level.png");
        assertThat(service.find(WORLD, HEX, 2)).map(HexMapImage::path).contains("w:map/-9_1/level.png");

        store("w:map/-9_1/0_level.png");
        assertThat(service.find(WORLD, HEX, 2)).map(HexMapImage::path).contains("w:map/-9_1/0_level.png");

        store("w:map/-9_1/2.png");
        assertThat(service.find(WORLD, HEX, 2)).map(HexMapImage::path).contains("w:map/-9_1/2.png");
    }

    @Test
    void aNewMapReplacesTheContentOfTheOldOne() {
        SAsset map = store("w:map/-9_1/0.png");
        when(assetService.updateContent(eq(map), any())).thenReturn(map);

        assertThat(service.save(WORLD, HEX, 0, new byte[] {1}, READ).createdAt())
                .isEqualTo(READ);

        verify(assetService, never()).saveAsset(any(), anyString(), any(), anyString(), any());
    }

    @Test
    void theFirstMapIsANewAsset() {
        when(assetService.saveAsset(eq(WORLD), eq("w:map/-9_1/0.png"), any(), anyString(), any()))
                .thenReturn(SAsset.builder().createdAt(CREATED).build());

        assertThat(service.save(WORLD, HEX, 0, new byte[] {1}, READ))
                .isEqualTo(new HexMapImage("w:map/-9_1/0.png", READ));
    }

    @Test
    void aZoneDoesNotShowTheMapOfTheMainWorld() {
        WorldId zone = WorldId.unchecked("earth:town:cellar:i-1");
        SAsset mainMap = store("w:map/-9_1/0.png");
        lenient().when(assetService.findByPath(zone, "w:map/-9_1/0.png")).thenReturn(Optional.of(mainMap));

        assertThat(service.find(zone, HEX, 0)).isEmpty();
    }

    @Test
    void theMapOfAZoneIsStoredInItsOwnFolderOfTheMainWorld() {
        String path = "w:map/zones/cellar/-9_1/0.png";
        when(assetService.saveAsset(eq(WORLD), eq(path), any(), anyString(), any()))
                .thenReturn(SAsset.builder().createdAt(CREATED).build());

        assertThat(service.save(WorldId.unchecked("earth:town:cellar"), HEX, 0, new byte[] {1}, READ))
                .isEqualTo(new HexMapImage(path, READ));
    }

    private SAsset store(String path) {
        SAsset asset =
                SAsset.builder().path(path).enabled(true).createdAt(CREATED).build();
        lenient().when(assetService.findByPath(WORLD, path)).thenReturn(Optional.of(asset));
        return asset;
    }
}
