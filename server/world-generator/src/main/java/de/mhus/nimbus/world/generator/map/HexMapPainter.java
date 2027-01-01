package de.mhus.nimbus.world.generator.map;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/** Draws a hex as a map with north at the top. Outside of the hex the image is transparent. */
class HexMapPainter {

    /** Pixels per column */
    static final int SCALE = 3;

    private static final int WATER_DEEP = 0x6FA0BC;
    private static final int RIVER = 0x5E9DC4;
    private static final int SHORE = 0x5F7F8C;
    private static final int FOREST = 0x86A56B;
    private static final int PATH_EDGE = 0x9C7F55;
    private static final Color TREE = new Color(0x5F8350);
    private static final Color TREE_EDGE = new Color(0x3F5C38);
    private static final Color ROOF = new Color(0xB5604A);
    private static final Color ROOF_EDGE = new Color(0x5A2E25);
    private static final Color HEX_EDGE = new Color(0x6E5B40);

    private static final double BIOME_SHARE = 0.12;
    private static final double MAX_SHADE = 0.16;
    private static final int DEEP_WATER = 14;

    /** Puddles are left out. */
    private static final int MIN_WATER_COLUMNS = 20;

    /** Lower things like fences and signposts are too small for a map. */
    private static final int MIN_BUILDING_HEIGHT = 3;

    private static final int MIN_BUILDING_COLUMNS = 9;
    private static final int TREE_DISTANCE = 8;
    private static final int FOREST_RADIUS = 11;
    private static final double FOREST_TREES = 1.2;

    private final HexMapData data;
    private final Integer biomeColor;
    private final int sizeX;
    private final int sizeZ;
    private final BitSet paths;
    private final BitSet buildings;
    private final BitSet rivers;

    /** @param biomeColor tint of the ground, null for none */
    HexMapPainter(HexMapData data, Integer biomeColor) {
        this.data = data;
        this.biomeColor = biomeColor;
        this.sizeX = data.sizeX();
        this.sizeZ = data.sizeZ();
        this.paths = new PathDetector(data).find();
        BitSet bridges = findBridges();
        this.paths.or(bridges);
        this.buildings = findBuildings(bridges);
        this.rivers = findRivers();
    }

    BufferedImage paint() {
        BufferedImage image = new BufferedImage(sizeX * SCALE, sizeZ * SCALE, BufferedImage.TYPE_INT_ARGB);
        paintGround(image);
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        paintTrees(graphics);
        paintBuildings(graphics);
        graphics.dispose();
        return cutHex(image);
    }

    HexMapService.MapContent content() {
        return new HexMapService.MapContent(
                components(buildings).size(),
                data.trees().size(),
                paths.cardinality(),
                data.freshWater().cardinality());
    }

    private void paintGround(BufferedImage image) {
        MapSurface[] surfaces = simplify();
        double[] light = blur(heights(), 2);
        double[] water = blur(mask(index -> surfaces[index] == MapSurface.WATER || rivers.get(index)), 1);
        double[] river = blur(mask(rivers::get), 2);
        double[] depth = blur(depths(), 2);
        double[] path = blur(mask(paths::get), 1);
        double[] forest = forestDensity();
        for (int pixelY = 0; pixelY < image.getHeight(); pixelY++) {
            for (int pixelX = 0; pixelX < image.getWidth(); pixelX++) {
                double x = (pixelX + 0.5) / SCALE - 0.5;
                double z = (image.getHeight() - pixelY - 0.5) / SCALE - 0.5;
                MapSurface surface = surfaceAt(surfaces, x, z);
                if (surface == null) {
                    continue;
                }
                double wet = valueAt(water, x, z);
                int color;
                if (wet > 0.5) {
                    color = mix(
                            MapSurface.WATER.getColor(), WATER_DEEP, Math.min(1, valueAt(depth, x, z) / DEEP_WATER));
                    color = mix(color, RIVER, Math.min(1, valueAt(river, x, z) * 1.5));
                } else {
                    color = groundColor(surface == MapSurface.WATER ? MapSurface.SAND : surface);
                    color = mix(color, FOREST, 0.75 * Math.clamp(valueAt(forest, x, z) / FOREST_TREES - 0.4, 0, 1));
                    color = shade(color, slope(light, x, z));
                }
                if (Math.abs(wet - 0.5) < 0.17) {
                    color = mix(color, SHORE, 0.7);
                }
                double onPath = valueAt(path, x, z);
                if (onPath > 0.5) {
                    color = MapSurface.PATH.getColor();
                } else if (onPath > 0.2) {
                    color = mix(color, PATH_EDGE, 0.75);
                }
                image.setRGB(pixelX, pixelY, 0xFF000000 | color);
            }
        }
    }

    private int groundColor(MapSurface surface) {
        return biomeColor == null ? surface.getColor() : mix(surface.getColor(), biomeColor, BIOME_SHARE);
    }

    /** Light from the north-west, only strong enough to recognize mountains. */
    private double slope(double[] heights, double x, double z) {
        double west = valueAt(heights, x - 1, z) - valueAt(heights, x + 1, z);
        double north = valueAt(heights, x, z + 1) - valueAt(heights, x, z - 1);
        return Math.clamp(-(west + north) * 0.06, -MAX_SHADE, MAX_SHADE);
    }

    private void paintTrees(Graphics2D graphics) {
        List<HexMapData.Tree> drawn = new ArrayList<>();
        List<HexMapData.Tree> trees = data.trees().stream()
                .sorted(Comparator.comparingDouble(HexMapData.Tree::z)
                        .reversed()
                        .thenComparingDouble(HexMapData.Tree::x))
                .toList();
        for (HexMapData.Tree tree : trees) {
            if (isFree(tree)
                    && drawn.stream()
                            .allMatch(
                                    other -> Math.hypot(other.x() - tree.x(), other.z() - tree.z()) >= TREE_DISTANCE)) {
                drawn.add(tree);
                paintTree(graphics, tree);
            }
        }
    }

    private boolean isFree(HexMapData.Tree tree) {
        int x = (int) Math.floor(tree.x()) - data.minX();
        int z = (int) Math.floor(tree.z()) - data.minZ();
        for (int nearZ = Math.max(0, z - 2); nearZ <= Math.min(sizeZ - 1, z + 2); nearZ++) {
            for (int nearX = Math.max(0, x - 2); nearX <= Math.min(sizeX - 1, x + 2); nearX++) {
                int index = nearZ * sizeX + nearX;
                if (paths.get(index) || buildings.get(index) || rivers.get(index)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void paintTree(Graphics2D graphics, HexMapData.Tree tree) {
        double x = (tree.x() - data.minX()) * SCALE;
        double y = (sizeZ - (tree.z() - data.minZ())) * SCALE;
        double size = 2.3 * SCALE;
        Shape shape;
        if (tree.conifer()) {
            Path2D triangle = new Path2D.Double();
            triangle.moveTo(x, y - size * 1.3);
            triangle.lineTo(x + size * 0.85, y + size * 0.8);
            triangle.lineTo(x - size * 0.85, y + size * 0.8);
            triangle.closePath();
            shape = triangle;
        } else {
            shape = new Ellipse2D.Double(x - size * 0.9, y - size * 0.9, size * 1.8, size * 1.8);
        }
        graphics.setColor(TREE);
        graphics.fill(shape);
        graphics.setColor(TREE_EDGE);
        graphics.setStroke(new BasicStroke(1.2f));
        graphics.draw(shape);
    }

    private void paintBuildings(Graphics2D graphics) {
        graphics.setColor(new Color(0, 0, 0, 50));
        buildings.stream().forEach(index -> graphics.fill(square(index, SCALE * 0.8)));
        graphics.setColor(ROOF_EDGE);
        graphics.setStroke(new BasicStroke(3f, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));
        buildings.stream().forEach(index -> graphics.draw(square(index, 0)));
        buildings.stream().forEach(index -> {
            int below = index - sizeX >= 0 && buildings.get(index - sizeX) ? data.structures()[index - sizeX] : 0;
            int right = buildings.get(index + 1) ? data.structures()[index + 1] : 0;
            int rise = (below == 0 ? 0 : Integer.signum(data.structures()[index] - below))
                    + (right == 0 ? 0 : Integer.signum(data.structures()[index] - right));
            graphics.setColor(new Color(shade(ROOF.getRGB(), rise * -0.09)));
            graphics.fill(square(index, 0));
        });
    }

    private Rectangle2D square(int index, double offset) {
        double x = index % sizeX;
        double z = index / sizeX;
        return new Rectangle2D.Double(x * SCALE + offset, (sizeZ - 1 - z) * SCALE + offset, SCALE, SCALE);
    }

    private BufferedImage cutHex(BufferedImage map) {
        double width = map.getWidth();
        double height = map.getHeight();
        Path2D hex = new Path2D.Double();
        hex.moveTo(width / 2, 1);
        hex.lineTo(width - 1, height / 4);
        hex.lineTo(width - 1, height * 3 / 4);
        hex.lineTo(width / 2, height - 1);
        hex.lineTo(1, height * 3 / 4);
        hex.lineTo(1, height / 4);
        hex.closePath();
        BufferedImage result = new BufferedImage(map.getWidth(), map.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.fill(hex);
        graphics.setComposite(AlphaComposite.SrcIn);
        graphics.drawImage(map, 0, 0, null);
        graphics.setComposite(AlphaComposite.SrcOver);
        graphics.setColor(HEX_EDGE);
        graphics.setStroke(new BasicStroke(2f));
        graphics.draw(hex);
        graphics.dispose();
        return result;
    }

    /** Roofs, a building is a group of columns next to each other. */
    private BitSet findBuildings(BitSet bridges) {
        return groups(
                index -> data.structures()[index] >= MIN_BUILDING_HEIGHT && !bridges.get(index), MIN_BUILDING_COLUMNS);
    }

    /** Bridges are drawn like paths: structures that cross water and are open below, except for their pillars. */
    private BitSet findBridges() {
        BitSet structures = new BitSet(sizeX * sizeZ);
        IntStream.range(0, sizeX * sizeZ)
                .filter(index -> data.structures()[index] > 0)
                .forEach(structures::set);
        BitSet result = new BitSet(sizeX * sizeZ);
        components(structures).stream()
                .filter(columns -> columns.stream()
                        .anyMatch(index -> data.decks().get(index) && data.surfaces()[index] == MapSurface.WATER))
                .filter(columns -> columns.stream().filter(data.decks()::get).count() * 2 > columns.size())
                .forEach(columns -> columns.forEach(result::set));
        return result;
    }

    /** Columns that fulfill the condition together with enough of their neighbors. */
    private BitSet groups(IntPredicate condition, int minColumns) {
        BitSet members = new BitSet(sizeX * sizeZ);
        IntStream.range(0, sizeX * sizeZ).filter(condition).forEach(members::set);
        BitSet result = new BitSet(sizeX * sizeZ);
        components(members).stream()
                .filter(columns -> columns.size() >= minColumns)
                .forEach(columns -> columns.forEach(result::set));
        return result;
    }

    /** Columns that are connected with each other. */
    private List<List<Integer>> components(BitSet members) {
        List<List<Integer>> components = new ArrayList<>();
        BitSet visited = new BitSet(sizeX * sizeZ);
        members.stream().filter(index -> !visited.get(index)).forEach(start -> {
            List<Integer> columns = new ArrayList<>();
            Deque<Integer> open = new ArrayDeque<>(List.of(start));
            visited.set(start);
            while (!open.isEmpty()) {
                int index = open.remove();
                columns.add(index);
                for (int near : new int[] {index - 1, index + 1, index - sizeX, index + sizeX}) {
                    if (near >= 0 && members.get(near) && !visited.get(near)) {
                        visited.set(near);
                        open.add(near);
                    }
                }
            }
            components.add(columns);
        });
        return components;
    }

    /** Rivers and lakes with one column more on each side, otherwise a brook could not be seen. */
    private BitSet findRivers() {
        BitSet result = new BitSet(sizeX * sizeZ);
        data.freshWater().stream().forEach(index -> {
            int x = index % sizeX;
            int z = index / sizeX;
            for (int near : new int[] {column(x - 1, z), column(x + 1, z), column(x, z - 1), column(x, z + 1), index}) {
                result.set(near, data.surfaces()[near] != null);
            }
        });
        return result;
    }

    /** Each column becomes what most columns around it are. Single blocks and paths vanish, areas stay. */
    private MapSurface[] simplify() {
        MapSurface[] current = data.surfaces().clone();
        double[] wet = blur(mask(index -> current[index] == MapSurface.WATER), 2);
        BitSet water = groups(index -> wet[index] > 0.5, MIN_WATER_COLUMNS);
        for (int index = 0; index < current.length; index++) {
            if (current[index] != null) {
                if (water.get(index)) {
                    current[index] = MapSurface.WATER;
                } else if (current[index] == MapSurface.WATER || paths.get(index)) {
                    // Becomes the ground around it
                    current[index] = MapSurface.PATH;
                }
            }
        }
        MapSurface[] result = current;
        for (int radius : new int[] {4, 2, 2}) {
            result = mostFrequent(result, radius);
        }
        return result;
    }

    private MapSurface[] mostFrequent(MapSurface[] surfaces, int radius) {
        MapSurface[] result = new MapSurface[surfaces.length];
        for (int z = 0; z < sizeZ; z++) {
            for (int x = 0; x < sizeX; x++) {
                int index = z * sizeX + x;
                // Water keeps its shape, rivers are narrow
                if (surfaces[index] == null || surfaces[index] == MapSurface.WATER) {
                    result[index] = surfaces[index];
                    continue;
                }
                int[] counts = new int[MapSurface.values().length];
                for (int nearZ = Math.max(0, z - radius); nearZ <= Math.min(sizeZ - 1, z + radius); nearZ++) {
                    for (int nearX = Math.max(0, x - radius); nearX <= Math.min(sizeX - 1, x + radius); nearX++) {
                        MapSurface near = surfaces[nearZ * sizeX + nearX];
                        if (near != null && near != MapSurface.PATH && near != MapSurface.WATER) {
                            counts[near.ordinal()]++;
                        }
                    }
                }
                MapSurface best = surfaces[index];
                for (MapSurface surface : MapSurface.values()) {
                    if (counts[surface.ordinal()] > counts[best.ordinal()]) {
                        best = surface;
                    }
                }
                result[index] = best;
            }
        }
        return result;
    }

    /** The surface with the largest weight of the four columns around the point, for round edges. */
    private MapSurface surfaceAt(MapSurface[] surfaces, double x, double z) {
        double[] weights = new double[MapSurface.values().length];
        MapSurface best = null;
        int left = (int) Math.floor(x);
        int south = (int) Math.floor(z);
        for (int nearZ = south; nearZ <= south + 1; nearZ++) {
            for (int nearX = left; nearX <= left + 1; nearX++) {
                MapSurface surface = surfaces[column(nearX, nearZ)];
                if (surface != null) {
                    weights[surface.ordinal()] += (1 - Math.abs(x - nearX)) * (1 - Math.abs(z - nearZ));
                    if (best == null || weights[surface.ordinal()] > weights[best.ordinal()]) {
                        best = surface;
                    }
                }
            }
        }
        return best;
    }

    private double valueAt(double[] values, double x, double z) {
        int left = (int) Math.floor(x);
        int south = (int) Math.floor(z);
        double partX = x - left;
        double partZ = z - south;
        return (values[column(left, south)] * (1 - partX) + values[column(left + 1, south)] * partX) * (1 - partZ)
                + (values[column(left, south + 1)] * (1 - partX) + values[column(left + 1, south + 1)] * partX) * partZ;
    }

    private int column(int x, int z) {
        return Math.clamp(z, 0, sizeZ - 1) * sizeX + Math.clamp(x, 0, sizeX - 1);
    }

    private double[] heights() {
        double[] result = new double[data.heights().length];
        for (int index = 0; index < result.length; index++) {
            result[index] = data.heights()[index] + data.water()[index];
        }
        return result;
    }

    private double[] depths() {
        double[] result = new double[data.water().length];
        for (int index = 0; index < result.length; index++) {
            result[index] = data.water()[index];
        }
        return result;
    }

    private double[] mask(IntPredicate condition) {
        double[] result = new double[sizeX * sizeZ];
        for (int index = 0; index < result.length; index++) {
            result[index] = condition.test(index) ? 1 : 0;
        }
        return result;
    }

    /** Trees around each column. */
    private double[] forestDensity() {
        double[] result = new double[sizeX * sizeZ];
        for (HexMapData.Tree tree : data.trees()) {
            int x = (int) Math.floor(tree.x()) - data.minX();
            int z = (int) Math.floor(tree.z()) - data.minZ();
            for (int nearZ = Math.max(0, z - FOREST_RADIUS); nearZ <= Math.min(sizeZ - 1, z + FOREST_RADIUS); nearZ++) {
                for (int nearX = Math.max(0, x - FOREST_RADIUS);
                        nearX <= Math.min(sizeX - 1, x + FOREST_RADIUS);
                        nearX++) {
                    double distance = Math.hypot(nearX - x, nearZ - z) / FOREST_RADIUS;
                    result[nearZ * sizeX + nearX] += Math.max(0, 1.5 * (1 - distance));
                }
            }
        }
        return result;
    }

    /** Mean of the columns around, those without ground do not count. */
    private double[] blur(double[] values, int radius) {
        double[] result = new double[values.length];
        for (int z = 0; z < sizeZ; z++) {
            for (int x = 0; x < sizeX; x++) {
                double sum = 0;
                int count = 0;
                for (int nearZ = Math.max(0, z - radius); nearZ <= Math.min(sizeZ - 1, z + radius); nearZ++) {
                    for (int nearX = Math.max(0, x - radius); nearX <= Math.min(sizeX - 1, x + radius); nearX++) {
                        int near = nearZ * sizeX + nearX;
                        if (data.surfaces()[near] != null) {
                            sum += values[near];
                            count++;
                        }
                    }
                }
                result[z * sizeX + x] = count == 0 ? 0 : sum / count;
            }
        }
        return result;
    }

    private static int mix(int color, int other, double share) {
        int result = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int from = color >> shift & 0xFF;
            int to = other >> shift & 0xFF;
            result |= (int) Math.round(from + (to - from) * share) << shift;
        }
        return result;
    }

    /** @param amount from -1 to 1, negative is brighter */
    private static int shade(int color, double amount) {
        return amount < 0 ? mix(color, 0xFFFFFF, -amount) : mix(color, 0x2A2418, amount);
    }
}
