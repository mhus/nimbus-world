package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.flat.water.FlatWater;
import de.mhus.nimbus.world.shared.generator.WFlat;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Map;

/** Draws a flat from above, north at the top, with shadows that show the shape of the terrain. */
class FlatPreview {

    private static final int GRID = 50;
    private static final int UNKNOWN_BLOCK = 0xB0A090;
    private static final Map<String, Integer> BLOCK_COLORS = Map.of(
            "n:g", 0x5E9C43,
            "n:d", 0x8A6440,
            "n:s", 0x8C8C8C,
            "n:sa", 0xE3D394,
            "n:ds", 0xE0BC74,
            "n:b", 0x4A4A4A,
            "n:sn", 0xF4F7FA,
            "n:w", 0x3F76C9,
            "n:o", 0x2E5FB0);

    private final WFlat flat;
    private final FlatWater water;

    FlatPreview(WFlat flat) {
        this.flat = flat;
        this.water = new FlatWater(flat);
    }

    /** Part of the flat in local coordinates. */
    record Section(int x, int z, int sizeX, int sizeZ) {}

    /**
     * @param heights true to color heights instead of blocks
     * @param scale   pixels per column
     */
    BufferedImage draw(Section section, boolean heights, int scale) {
        BufferedImage image =
                new BufferedImage(section.sizeX() * scale, section.sizeZ() * scale, BufferedImage.TYPE_INT_RGB);
        int[] range = heightRange(section);
        for (int localZ = 0; localZ < section.sizeZ(); localZ++) {
            for (int localX = 0; localX < section.sizeX(); localX++) {
                int rgb = colorOf(section.x() + localX, section.z() + localZ, heights, range);
                int top = (section.sizeZ() - 1 - localZ) * scale;
                for (int i = 0; i < scale * scale; i++) {
                    image.setRGB(localX * scale + i % scale, top + i / scale, rgb);
                }
            }
        }
        drawGrid(image, section, scale);
        return image;
    }

    private int colorOf(int x, int z, boolean heights, int[] range) {
        int level = flat.getLevel(x, z);
        int column = flat.getColumn(x, z);
        Color color;
        int surface = water.surfaceAt(x, z);
        if (surface != FlatWater.NONE) {
            float depth = Math.min(1f, (surface - level) / 30f);
            color = surface == flat.getSeaLevel()
                    ? new Color(0.25f - 0.2f * depth, 0.55f - 0.35f * depth, 0.85f - 0.35f * depth)
                    : new Color(0.3f - 0.2f * depth, 0.65f - 0.35f * depth, 0.95f - 0.35f * depth);
        } else if (heights) {
            float share = (level - range[0]) / (float) Math.max(1, range[1] - range[0]);
            color = Color.getHSBColor(0.33f * (1 - share), 0.65f, 0.9f);
        } else {
            color = new Color(blockColor(column));
        }
        int west = visibleLevel(x - 1, z);
        int north = visibleLevel(x, z + 1);
        int visible = visibleLevel(x, z);
        int slope = (west < 0 ? 0 : visible - west) + (north < 0 ? 0 : visible - north);
        double light = Math.clamp(1 + slope * 0.09, 0.45, 1.35);
        // What belongs to the neighbors or was not shaped yet stays pale
        double paleness = column == WFlat.MATERIAL_NOT_SET || column == WFlat.MATERIAL_NOT_SET_MUTABLE ? 0.55 : 0;
        return new Color(
                        shade(color.getRed(), light, paleness),
                        shade(color.getGreen(), light, paleness),
                        shade(color.getBlue(), light, paleness))
                .getRGB();
    }

    /** Height of the ground or of the water above it. */
    private int visibleLevel(int x, int z) {
        return Math.max(flat.getLevelRobust(x, z), water.surfaceAt(x, z));
    }

    private int blockColor(int column) {
        WFlat.MaterialDefinition material = column == WFlat.MATERIAL_NOT_SET ? null : flat.getMaterial(column);
        return material == null
                ? UNKNOWN_BLOCK
                : BlockDef.of(material.getBlockDef())
                        .map(def -> BLOCK_COLORS.getOrDefault(def.getBlockTypeId(), UNKNOWN_BLOCK))
                        .orElse(UNKNOWN_BLOCK);
    }

    private static int shade(int value, double light, double paleness) {
        double lit = value * light;
        return (int) Math.clamp(lit + (110 - lit) * paleness, 0, 255);
    }

    private int[] heightRange(Section section) {
        int min = 255;
        int max = 0;
        for (int z = section.z(); z < section.z() + section.sizeZ(); z++) {
            for (int x = section.x(); x < section.x() + section.sizeX(); x++) {
                min = Math.min(min, flat.getLevel(x, z));
                max = Math.max(max, flat.getLevel(x, z));
            }
        }
        return new int[] {Math.max(min, flat.getSeaLevel()), max};
    }

    /** Lines with world coordinates. */
    private void drawGrid(BufferedImage image, Section section, int scale) {
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int worldX = flat.getMountX() + section.x();
        int worldZ = flat.getMountZ() + section.z();
        for (int x = Math.ceilDiv(worldX, GRID) * GRID; x < worldX + section.sizeX(); x += GRID) {
            int pixel = (x - worldX) * scale;
            graphics.setColor(new Color(0, 0, 0, 60));
            graphics.drawLine(pixel, 0, pixel, image.getHeight());
            graphics.setColor(Color.BLACK);
            graphics.drawString("x " + x, pixel + 2, 11);
        }
        for (int z = Math.ceilDiv(worldZ, GRID) * GRID; z < worldZ + section.sizeZ(); z += GRID) {
            int pixel = image.getHeight() - (z - worldZ) * scale;
            graphics.setColor(new Color(0, 0, 0, 60));
            graphics.drawLine(0, pixel, image.getWidth(), pixel);
            graphics.setColor(Color.BLACK);
            graphics.drawString("z " + z, 2, pixel - 2);
        }
        graphics.dispose();
    }
}
