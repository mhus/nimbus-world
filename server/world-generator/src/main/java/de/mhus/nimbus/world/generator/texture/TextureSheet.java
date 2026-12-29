package de.mhus.nimbus.world.generator.texture;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

/** Draws textures side by side with their names, to look at them. */
public final class TextureSheet {

    private static final int COLUMNS = 10;
    private static final int TILE = 96;
    private static final int GAP = 8;
    private static final int LABEL = 16;
    private static final int LABEL_LENGTH = 17;

    /** @param image null for a missing texture */
    public record Tile(String label, BufferedImage image) {}

    private TextureSheet() {}

    public static BufferedImage draw(List<Tile> tiles) {
        int columns = Math.min(COLUMNS, tiles.size());
        int rows = Math.ceilDiv(tiles.size(), COLUMNS);
        BufferedImage sheet =
                new BufferedImage(columns * (TILE + GAP), rows * (TILE + GAP + LABEL), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = sheet.createGraphics();
        try {
            // Neither black nor white, so that transparent parts are visible
            graphics.setColor(new Color(70, 90, 120));
            graphics.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
            for (int index = 0; index < tiles.size(); index++) {
                draw(
                        graphics,
                        tiles.get(index),
                        index % COLUMNS * (TILE + GAP),
                        index / COLUMNS * (TILE + GAP + LABEL));
            }
        } finally {
            graphics.dispose();
        }
        return sheet;
    }

    private static void draw(Graphics2D graphics, Tile tile, int x, int y) {
        BufferedImage image = tile.image();
        if (image == null) {
            graphics.setColor(Color.RED);
            graphics.drawRect(x, y, TILE - 1, TILE - 1);
        } else {
            // An animation has its frames below each other, only the first one is drawn
            int height = Math.min(image.getHeight(), image.getWidth());
            graphics.drawImage(image, x, y, x + TILE, y + TILE, 0, 0, image.getWidth(), height, null);
        }
        graphics.setColor(Color.WHITE);
        String label = tile.label();
        graphics.drawString(
                label.length() > LABEL_LENGTH ? label.substring(0, LABEL_LENGTH) : label, x, y + TILE + LABEL - 4);
    }
}
