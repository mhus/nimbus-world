package de.mhus.nimbus.world.generator.texture;

import java.awt.image.BufferedImage;

/** Reduces a large generated image to the few pixels of a block texture. */
public final class PixelArt {

    private static final int OPAQUE = 0xFF;

    private PixelArt() {}

    /**
     * Each target pixel gets the mean color of its area. Pixels are either opaque or fully
     * transparent, because soft edges look blurred on a block.
     */
    public static BufferedImage reduce(BufferedImage source, int size) {
        if (source.getWidth() < size || source.getHeight() < size) {
            throw new IllegalArgumentException("The image is smaller than " + size + " pixels");
        }
        BufferedImage target = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                target.setRGB(
                        x,
                        y,
                        meanColor(
                                source,
                                x * source.getWidth() / size,
                                y * source.getHeight() / size,
                                (x + 1) * source.getWidth() / size,
                                (y + 1) * source.getHeight() / size));
            }
        }
        return target;
    }

    private static int meanColor(BufferedImage source, int fromX, int fromY, int toX, int toY) {
        long alpha = 0;
        long red = 0;
        long green = 0;
        long blue = 0;
        for (int y = fromY; y < toY; y++) {
            for (int x = fromX; x < toX; x++) {
                int color = source.getRGB(x, y);
                int weight = color >>> 24;
                alpha += weight;
                red += (long) weight * (color >> 16 & 0xFF);
                green += (long) weight * (color >> 8 & 0xFF);
                blue += (long) weight * (color & 0xFF);
            }
        }
        long pixels = (long) (toX - fromX) * (toY - fromY);
        if (alpha * 2 < pixels * OPAQUE) {
            return 0;
        }
        return OPAQUE << 24 | (int) (red / alpha) << 16 | (int) (green / alpha) << 8 | (int) (blue / alpha);
    }
}
