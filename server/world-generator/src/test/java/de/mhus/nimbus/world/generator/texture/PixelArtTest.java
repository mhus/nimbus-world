package de.mhus.nimbus.world.generator.texture;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.util.List;
import org.junit.jupiter.api.Test;

class PixelArtTest {

    @Test
    void takesTheMeanColorAndHasNoSoftEdges() {
        BufferedImage source = new BufferedImage(4, 2, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 2, 2, new int[] {0xFF100000, 0xFF300000, 0xFF100000, 0xFF300000}, 0, 2);
        source.setRGB(2, 0, 0xFFFFFFFF);

        BufferedImage reduced = PixelArt.reduce(source, 2);

        assertThat(reduced.getRGB(0, 0)).isEqualTo(0xFF200000);
        assertThat(reduced.getRGB(1, 0)).isEqualTo(0xFFFFFFFF);
        assertThat(reduced.getRGB(1, 1)).isZero();
    }

    @Test
    void sheetShowsTheFirstFrameAndMarksMissingTextures() {
        BufferedImage animation = new BufferedImage(1, 2, BufferedImage.TYPE_INT_ARGB);
        animation.setRGB(0, 0, 0xFF00FF00);
        animation.setRGB(0, 1, 0xFF0000FF);

        BufferedImage sheet = TextureSheet.draw(
                List.of(new TextureSheet.Tile("water", animation), new TextureSheet.Tile("missing", null)));

        assertThat(sheet.getRGB(50, 90)).isEqualTo(0xFF00FF00);
        assertThat(sheet.getRGB(104, 0)).isEqualTo(0xFFFF0000);
    }
}
