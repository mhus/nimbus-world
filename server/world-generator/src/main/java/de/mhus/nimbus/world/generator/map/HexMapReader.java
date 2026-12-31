package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.WChunkInfo;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Collects from the chunks what a map shows. Chunks know the layer and the plant each block belongs to. */
class HexMapReader {

    /** Groups of generated and of single plants, with the name of the plant after the position. */
    private static final Pattern PLANT = Pattern.compile("g[fp]_.*");

    private static final Pattern CONIFER = Pattern.compile(".*(spruce|pine|fir|conifer|larch).*");
    private static final String SEA_BLOCK = "n:o";
    private static final int MIN_TREE_HEIGHT = 4;

    /** A deck with its railing. */
    private static final int MAX_DECK_HEIGHT = 3;

    private final HexMapData data;
    private final List<HexMapData.Tree> trees = new ArrayList<>();
    private final int centerX;
    private final int centerZ;
    private final int noGround;
    private final Set<String> structureLayers;
    private final Set<GroundColumn> hidden;
    private final Map<String, Plant> plants = new HashMap<>();
    /** Height of the lowest block of a building above the ground by column. */
    private final Map<Integer, Integer> undersides = new HashMap<>();

    /**
     * @param noGround        height of columns without ground
     * @param structureLayers names of the layers with buildings
     * @param hidden          columns with something that must stay a secret
     */
    HexMapReader(
            int centerX,
            int centerZ,
            int gridSize,
            int noGround,
            Set<String> structureLayers,
            Set<GroundColumn> hidden) {
        this.data = HexMapData.empty(centerX, centerZ, gridSize, trees);
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.noGround = noGround;
        this.structureLayers = structureLayers;
        this.hidden = hidden;
    }

    void read(ChunkData chunk, WChunkInfo info) {
        if (chunk.getHeightData() == null) {
            return;
        }
        chunk.getHeightData().forEach(this::readHeight);
        Map<String, String> layers = info == null ? Map.of() : info.getBlockLayers();
        Map<String, String> groups = info == null ? Map.of() : info.getBlockGroups();
        lowerBuiltGround(chunk, layers, groups);
        for (Block block : chunk.getBlocks() == null ? List.<Block>of() : chunk.getBlocks()) {
            Vector3Int position = block.getPosition();
            if (position != null
                    && isInHex(position.getX(), position.getZ())
                    && !BlockUtil.isAirType(block.getBlockTypeId())) {
                String key = position.getX() + "," + position.getY() + "," + position.getZ();
                readBlock(block, layers.get(key), groups.get(key));
            }
        }
    }

    HexMapData finish() {
        coverHidden();
        undersides.forEach((index, underside) -> data.decks()
                .set(
                        index,
                        underside > data.water()[index] + 1 && data.structures()[index] - underside < MAX_DECK_HEIGHT));
        trees.clear();
        plants.forEach((group, plant) -> {
            if (plant.maxY - plant.minY + 1 >= MIN_TREE_HEIGHT) {
                trees.add(new HexMapData.Tree(
                        plant.sumX / plant.blocks + 0.5,
                        plant.sumZ / plant.blocks + 0.5,
                        CONIFER.matcher(group).matches()));
            }
        });
        return data;
    }

    /** The floor of a hidden building would show on the ground, so the ground around it goes on. */
    private void coverHidden() {
        Set<Integer> open = hidden.stream()
                .filter(column -> data.contains(column.x(), column.z()))
                .map(column -> data.index(column.x(), column.z()))
                .filter(this::isGround)
                .collect(Collectors.toCollection(TreeSet::new));
        Map<Integer, Integer> covers = new HashMap<>();
        do {
            covers.clear();
            for (int index : open) {
                neighborsOf(index)
                        .filter(neighbor -> !open.contains(neighbor) && isGround(neighbor))
                        .findFirst()
                        .ifPresent(neighbor -> covers.put(index, neighbor));
            }
            covers.forEach((index, neighbor) -> {
                data.surfaces()[index] = data.surfaces()[neighbor];
                data.heights()[index] = data.heights()[neighbor];
            });
            open.removeAll(covers.keySet());
        } while (!covers.isEmpty());
    }

    private IntStream neighborsOf(int index) {
        int x = index % data.sizeX();
        int z = index / data.sizeX();
        return IntStream.of(
                x > 0 ? index - 1 : index,
                x < data.sizeX() - 1 ? index + 1 : index,
                z > 0 ? index - data.sizeX() : index,
                z < data.sizeZ() - 1 ? index + data.sizeX() : index);
    }

    private boolean isGround(int index) {
        return data.surfaces()[index] != null && data.water()[index] == 0;
    }

    private void readHeight(String key, int[] height) {
        String[] position = key.split(",");
        int x = Integer.parseInt(position[0]);
        int z = Integer.parseInt(position[1]);
        if (!isInHex(x, z) || height[0] == noGround) {
            return;
        }
        int index = data.index(x, z);
        data.heights()[index] = height[0];
        data.surfaces()[index] = MapSurface.ROCK;
        if (height.length > 1 && height[1] > height[0]) {
            data.water()[index] = height[1] - height[0];
            data.surfaces()[index] = MapSurface.WATER;
        }
    }

    private void readBlock(Block block, String layer, String group) {
        Vector3Int position = block.getPosition();
        int index = data.index(position.getX(), position.getZ());
        if (data.surfaces()[index] == null) {
            return;
        }
        int height = position.getY() - data.heights()[index];
        if (isPlant(group)) {
            plants.computeIfAbsent(group, name -> new Plant()).add(position);
        } else if (isStructure(layer)) {
            if (height > 0 && !hidden.contains(new GroundColumn(position.getX(), position.getZ()))) {
                data.structures()[index] = Math.max(data.structures()[index], height);
                undersides.merge(index, height, Math::min);
            }
        } else if (data.water()[index] > 0) {
            if (height == data.water()[index] && !SEA_BLOCK.equals(block.getBlockTypeId())) {
                data.freshWater().set(index);
            }
        } else if (height == 0) {
            data.surfaces()[index] = MapSurface.ofBlock(block.getBlockTypeId());
        }
    }

    /** The height of a chunk can be the roof of a building instead of the ground below it. */
    private void lowerBuiltGround(ChunkData chunk, Map<String, String> layers, Map<String, String> groups) {
        Map<Integer, Integer> grounds = new HashMap<>();
        Map<Integer, Integer> floors = new HashMap<>();
        BitSet built = new BitSet();
        for (Block block : chunk.getBlocks() == null ? List.<Block>of() : chunk.getBlocks()) {
            Vector3Int position = block.getPosition();
            if (position == null || !isInHex(position.getX(), position.getZ())) {
                continue;
            }
            int index = data.index(position.getX(), position.getZ());
            String key = position.getX() + "," + position.getY() + "," + position.getZ();
            if (isStructure(layers.get(key))) {
                floors.merge(index, position.getY(), Math::min);
                if (position.getY() == data.heights()[index]) {
                    built.set(index);
                }
            } else if (!isPlant(groups.get(key))) {
                grounds.merge(index, position.getY(), Math::max);
            }
        }
        // Water stays, a floor on the level of the ground is no building yet
        built.stream()
                .filter(this::isGround)
                .forEach(index -> data.heights()[index] =
                        Math.min(data.heights()[index], grounds.getOrDefault(index, floors.get(index))));
    }

    private static boolean isPlant(String group) {
        return group != null && PLANT.matcher(group).matches();
    }

    /** A chunk that was not stored completely names the model after the layer. */
    private boolean isStructure(String layer) {
        return layer != null && structureLayers.contains(layer.split(":", 2)[0]);
    }

    private boolean isInHex(int x, int z) {
        return data.contains(x, z) && HexMathUtil.isPointInHex(x, z, centerX, centerZ, data.sizeZ());
    }

    private static final class Plant {
        private double sumX;
        private double sumZ;
        private int blocks;
        private int minY = Integer.MAX_VALUE;
        private int maxY = Integer.MIN_VALUE;

        private void add(Vector3Int position) {
            sumX += position.getX();
            sumZ += position.getZ();
            blocks++;
            minY = Math.min(minY, position.getY());
            maxY = Math.max(maxY, position.getY());
        }
    }
}
