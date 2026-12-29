package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.TextureLibraryService.Origin;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TextureLibraryServiceTest {

    private static final WorldId MC = WorldId.of("@shared:mc").orElseThrow();
    private static final Origin ORIGIN = new Origin("https://example.org/pack", "Someone", "CC BY-SA 4.0");
    private static final String PATH = "textures/oak.png";

    private final SAssetService assetService = mock(SAssetService.class);
    private final TextureLibraryService service = new TextureLibraryService(assetService);

    @Test
    void storesTheOriginWithTheTexture() throws IOException {
        service.store(MC, PATH, png(), ORIGIN, Map.of("prompt", "oak"), false, "test");

        ArgumentCaptor<AssetMetadata> captor = ArgumentCaptor.forClass(AssetMetadata.class);
        verify(assetService).saveAsset(eq(MC), eq(PATH), any(), eq("test"), captor.capture());
        AssetMetadata metadata = captor.getValue();
        assertThat(metadata.getSource()).isEqualTo("https://example.org/pack");
        assertThat(metadata.getAuthor()).isEqualTo("Someone");
        assertThat(metadata.getLicense()).isEqualTo("CC BY-SA 4.0");
        assertThat(metadata.getWidth()).isEqualTo(16);
    }

    @Test
    void replacesOnlyWhenAsked() throws IOException {
        SAsset existing = new SAsset();
        when(assetService.findByPath(MC, PATH)).thenReturn(Optional.of(existing));
        when(assetService.updateContent(eq(existing), any())).thenReturn(existing);
        when(assetService.updateMetadata(eq(existing), any())).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.store(MC, PATH, png(), ORIGIN, Map.of(), false, "test"))
                .hasMessageContaining("exists already");
        assertThat(service.store(MC, PATH, png(), ORIGIN, Map.of(), true, "test"))
                .isSameAs(existing);
    }

    @Test
    void refusesOtherContentAndAMissingLicense() {
        assertThatThrownBy(() -> service.store(MC, PATH, new byte[] {1, 2}, ORIGIN, Map.of(), false, "test"))
                .hasMessageContaining("Not a readable image");
        assertThatThrownBy(() -> new Origin("https://example.org", "Someone", " "))
                .hasMessageContaining("license");
    }

    @Test
    void changesNoOriginIfAnAssetIsMissing() {
        when(assetService.findByPath(MC, PATH)).thenReturn(Optional.of(new SAsset()));

        assertThatThrownBy(() -> service.setOrigin(MC, List.of(PATH, "textures/typo.png"), ORIGIN))
                .hasMessageContaining("textures/typo.png");
        verify(assetService, never()).updateMetadata(any(), any());
        assertThat(service.setOrigin(MC, List.of(PATH), ORIGIN)).isEqualTo(1);
    }

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", out);
        return out.toByteArray();
    }
}
