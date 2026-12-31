package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainColumn;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The surface of a GROUND layer as it is stored, the rendered chunks may be older. Every chunk is read only once,
 * so use a new instance after changes.
 */
public class GroundSurface {

    private static final String BEDROCK = "n:b";

    private final WWorld world;
    /** Content by chunk key. */
    private final Function<String, Optional<LayerChunkData>> source;

    private final Map<String, Map<TerrainColumn, GroundColumn>> chunks = new HashMap<>();

    public GroundSurface(WLayerService layerService, WWorld world, WLayer layer) {
        this(layerService, world, layer, Map.of());
    }

    /** @param planned content that is not stored yet by chunk key, it counts instead of the stored one */
    public GroundSurface(WLayerService layerService, WWorld world, WLayer layer, Map<String, LayerChunkData> planned) {
        this(world, key -> layerService.loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), key), planned);
    }

    public GroundSurface(
            WWorld world, Function<String, Optional<LayerChunkData>> source, Map<String, LayerChunkData> planned) {
        this.world = world;
        this.source = key -> Optional.ofNullable(planned.get(key)).or(() -> source.apply(key));
    }

    /**
     * @param top   upper end of the ground
     * @param above what is above it by height, e.g. water or a bridge
     */
    record GroundColumn(LayerBlock top, SortedMap<Integer, LayerBlock> above) {

        int level() {
            return top.getBlock().getPosition().getY();
        }
    }

    /**
     * What a plant can stand on.
     *
     * @param ground height of the ground
     * @param water  height of the water above it, the same as the ground if there is none
     */
    public record Footing(int ground, int water) {

        public boolean isFlooded() {
            return water > ground;
        }

        /** The plant is on the water and not on the ground below. */
        boolean isAfloat(int footLevel) {
            return isFlooded() && footLevel > water;
        }

        int standingLevel(boolean afloat) {
            return afloat ? water : ground;
        }
    }

    /** @return null if there is no ground */
    public Footing findFooting(int x, int z) {
        return findFooting(new TerrainColumn(x, z));
    }

    /** @return null if there is no ground */
    Footing findFooting(TerrainColumn column) {
        GroundColumn found = findColumn(column);
        if (found == null) {
            return null;
        }
        int water = found.above().values().stream()
                .filter(GroundSurface::isWater)
                .mapToInt(block -> block.getBlock().getPosition().getY())
                .max()
                .orElse(found.level());
        return new Footing(found.level(), water);
    }

    /** @return null if there is no ground */
    GroundColumn findColumn(TerrainColumn column) {
        return chunks.computeIfAbsent(
                        TypeUtil.toStringChunkCoord(world.getChunkX(column.x()), world.getChunkZ(column.z())),
                        this::load)
                .get(column);
    }

    /**
     * The upper end of the ground. What floats above it is ignored, e.g. a bridge or the water of a lake.
     *
     * @return null if there is no ground
     */
    public LayerBlock findBlock(TerrainColumn column) {
        GroundColumn ground = findColumn(column);
        return ground == null ? null : ground.top();
    }

    /** @return null if there is no ground */
    public Integer findLevel(int x, int z) {
        GroundColumn ground = findColumn(new TerrainColumn(x, z));
        return ground == null ? null : ground.level();
    }

    /** The ground around the hex of a flat on some of its sides, in coordinates of the flat. */
    public StepCloser.FixedGround around(WFlat flat, Set<WHexGrid.EDGE> sides) {
        HexArea hex = HexArea.of(flat, world);
        return (x, z) -> hex.contains(x, z) || !sides.contains(hex.sideOf(x, z))
                ? null
                : findLevel(flat.getMountX() + x, flat.getMountZ() + z);
    }

    private Map<TerrainColumn, GroundColumn> load(String chunkKey) {
        List<LayerBlock> blocks =
                source.apply(chunkKey).map(chunk -> chunk.getBlocks()).orElseGet(List::of);
        Map<TerrainColumn, TreeMap<Integer, LayerBlock>> columns = new HashMap<>();
        for (LayerBlock block : blocks) {
            if (block.getBlock() == null || block.getBlock().getPosition() == null) {
                continue;
            }
            var position = block.getBlock().getPosition();
            columns.computeIfAbsent(new TerrainColumn(position.getX(), position.getZ()), column -> new TreeMap<>())
                    .put(position.getY(), block);
        }
        Map<TerrainColumn, GroundColumn> surface = new HashMap<>();
        columns.forEach((column, levels) -> {
            Integer top = findTop(levels);
            if (top != null) {
                surface.put(column, new GroundColumn(levels.get(top), levels.tailMap(top, false)));
            }
        });
        return surface;
    }

    /**
     * Top of the lowest blocks that are not interrupted. Bedrock with other ground above it is left over from the
     * closed sides of a neighbor, so the ground above it counts.
     *
     * @return null if there is only water
     */
    private static Integer findTop(TreeMap<Integer, LayerBlock> levels) {
        Integer bedrock = null;
        for (int start : levels.keySet()) {
            if (isWater(levels.get(start)) || levels.containsKey(start - 1) && !isWater(levels.get(start - 1))) {
                continue;
            }
            int top = findEnd(levels, start);
            if (!BEDROCK.equals(typeOf(levels.get(top)))) {
                return top;
            }
            bedrock = bedrock == null ? top : bedrock;
        }
        return bedrock;
    }

    private static int findEnd(TreeMap<Integer, LayerBlock> levels, int start) {
        int top = start;
        while (true) {
            LayerBlock next = levels.get(top + 1);
            if (next != null && !isWater(next)) {
                top++;
            } else if (next != null
                    && levels.containsKey(top + 2)
                    && typeOf(levels.get(top)).equals(typeOf(levels.get(top + 2)))) {
                // Water in the side of a slope
                top += 2;
            } else {
                return top;
            }
        }
    }

    private static boolean isWater(LayerBlock block) {
        return GroundHeights.isWater(typeOf(block));
    }

    private static String typeOf(LayerBlock block) {
        return block.getBlock().getBlockTypeId();
    }
}
