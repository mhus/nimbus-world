package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;
import org.apache.commons.lang3.StringUtils;

/**
 * The ground of one layer with its uncommitted changes, and the changes made to it by
 * one operation. Chunks are loaded when they are needed.
 *
 * <p>Only the visible skin of the ground is stored, below there is nothing. Removing a
 * block therefore closes the holes that would open next to it.
 */
class GroundTerrain implements PathFinder.Terrain {

    private static final int HEADROOM = 3;

    private final WLayer layer;
    private final int epoch;
    private final int chunkSize;
    private final WLayerService layerService;
    private final GroundSurveyService surveyService;

    private final Map<Vector3Int, LayerBlock> drafts;
    private final List<WLayer> otherLayers;
    private final Set<Vector3Int> otherDrafts = new HashSet<>();
    /** Positions where a draft of another layer removes the block of this layer, by layerDataId. */
    private final Map<String, Set<Vector3Int>> otherRemovals = new HashMap<>();

    private final Set<PathFinder.Column> loadedChunks = new HashSet<>();
    private final Map<PathFinder.Column, NavigableMap<Integer, LayerBlock>> columns = new HashMap<>();
    private final Set<Vector3Int> obstacles = new HashSet<>();
    private final Set<PathFinder.Column> water = new HashSet<>();

    private final Map<Vector3Int, LayerBlock> changes = new LinkedHashMap<>();

    GroundTerrain(
            WLayer layer,
            int epoch,
            int chunkSize,
            WLayerService layerService,
            EditDraftService draftService,
            GroundSurveyService surveyService) {
        this.layer = layer;
        this.epoch = epoch;
        this.chunkSize = chunkSize;
        this.layerService = layerService;
        this.surveyService = surveyService;
        this.drafts = draftService.findBlocks(layer, epoch, "");
        this.otherLayers = layerService.findByWorldId(layer.getWorldId()).stream()
                .filter(other -> other.isEnabled()
                        && other.getLayerDataId() != null
                        && !other.getLayerDataId().equals(layer.getLayerDataId())
                        && other.getEpoches() != null
                        && other.getEpoches().contains(epoch))
                .toList();
        for (WLayer other : otherLayers) {
            Set<Vector3Int> removals = new HashSet<>();
            draftService.findBlocksByModel(other, epoch).values().stream()
                    .flatMap(Collection::stream)
                    .forEach(block -> (isAir(block) ? removals : otherDrafts)
                            .add(block.getBlock().getPosition()));
            otherRemovals.put(other.getLayerDataId(), removals);
        }
    }

    @Override
    public Integer ground(int x, int z) {
        NavigableMap<Integer, LayerBlock> column = column(x, z);
        return column.isEmpty() || water.contains(new PathFinder.Column(x, z)) ? null : column.lastKey();
    }

    @Override
    public boolean isFree(int x, int y, int z) {
        Integer ground = ground(x, z);
        int from = ground == null ? y : Math.min(ground + 1, y);
        // A path below the ground is open to the top, it must not undermine anything
        int to = (ground == null ? y : Math.max(ground, y)) + HEADROOM;
        for (int height = from; height <= to; height++) {
            Vector3Int position = vector(x, height, z);
            if (obstacles.contains(position) || otherDrafts.contains(position)) {
                return false;
            }
        }
        return true;
    }

    /** The highest block of a column that has ground. */
    LayerBlock surface(int x, int z) {
        return column(x, z).lastEntry().getValue();
    }

    /** The block of this layer at the position, with drafts, null if there is none. */
    LayerBlock block(Vector3Int position) {
        return column(position.getX(), position.getZ()).get(position.getY());
    }

    /** Replace the ground of a column, so that its highest block is at y. */
    void level(int x, int y, int z, LayerBlock surface) {
        NavigableMap<Integer, LayerBlock> column = column(x, z);
        LayerBlock filling = column.lastEntry().getValue();
        if (y > column.lastKey() && filling.getBlock().getOffsets() != null) {
            // Moved corners of a surface would leave gaps to the block that is now above it
            Vector3Int covered = filling.getBlock().getPosition();
            set(covered, copyTo(filling, covered));
        }
        for (int height = column.lastKey() + 1; height < y; height++) {
            set(vector(x, height, z), copyTo(filling, vector(x, height, z)));
        }
        set(vector(x, y, z), surface);
        // Includes the hollow inside of the ground, which would be visible otherwise
        remove(IntStream.rangeClosed(y + 1, column.lastKey())
                .mapToObj(height -> vector(x, height, z))
                .toList());
    }

    void set(Vector3Int position, LayerBlock block) {
        column(position.getX(), position.getZ()).put(position.getY(), block);
        changes.put(position, block);
    }

    /**
     * Remove blocks and close the holes next to them.
     *
     * @return number of positions that had a block
     */
    int remove(Collection<Vector3Int> positions) {
        Map<PathFinder.Column, NavigableMap<Integer, LayerBlock>> before = new HashMap<>();
        for (Vector3Int position : positions) {
            for (Vector3Int neighbour : neighbours(position)) {
                before.computeIfAbsent(
                        new PathFinder.Column(neighbour.getX(), neighbour.getZ()),
                        key -> new TreeMap<>(column(key.x(), key.z())));
            }
        }
        int removed = 0;
        for (Vector3Int position : positions) {
            if (column(position.getX(), position.getZ()).remove(position.getY()) != null) {
                changes.put(position, ModelEditService.air(position));
                removed++;
            }
        }
        Set<Vector3Int> cleared = new HashSet<>(positions);
        for (Vector3Int position : positions) {
            for (Vector3Int neighbour : neighbours(position)) {
                closeHole(neighbour, cleared, before.get(new PathFinder.Column(neighbour.getX(), neighbour.getZ())));
            }
        }
        return removed;
    }

    private void closeHole(
            Vector3Int position, Set<Vector3Int> cleared, NavigableMap<Integer, LayerBlock> columnBefore) {
        Map.Entry<Integer, LayerBlock> above = columnBefore.higherEntry(position.getY());
        if (above != null && !cleared.contains(position) && !columnBefore.containsKey(position.getY())) {
            set(position, copyTo(above.getValue(), position));
        }
    }

    Collection<LayerBlock> changes() {
        return changes.values();
    }

    private NavigableMap<Integer, LayerBlock> column(int x, int z) {
        PathFinder.Column chunk = new PathFinder.Column(Math.floorDiv(x, chunkSize), Math.floorDiv(z, chunkSize));
        if (loadedChunks.add(chunk)) {
            loadChunk(chunk);
        }
        return columns.computeIfAbsent(new PathFinder.Column(x, z), key -> new TreeMap<>());
    }

    private void loadChunk(PathFinder.Column chunk) {
        for (LayerBlock block : blocksOf(layer, chunk)) {
            put(block);
        }
        drafts.values().stream()
                .filter(block -> chunk.equals(chunkOf(block.getBlock().getPosition())))
                .forEach(this::put);
        for (WLayer other : otherLayers) {
            Set<Vector3Int> removals = otherRemovals.get(other.getLayerDataId());
            blocksOf(other, chunk).stream()
                    .map(block -> block.getBlock().getPosition())
                    .filter(position -> !removals.contains(position))
                    .forEach(obstacles::add);
        }
        List<GroundColumn> area = new ArrayList<>();
        for (int x = chunk.x() * chunkSize; x < (chunk.x() + 1) * chunkSize; x++) {
            for (int z = chunk.z() * chunkSize; z < (chunk.z() + 1) * chunkSize; z++) {
                area.add(new GroundColumn(x, z));
            }
        }
        Map<GroundColumn, GroundLevel> levels =
                surveyService.groundLevels(WorldId.of(layer.getWorldId()).orElseThrow(), epoch, area);
        levels.forEach((position, level) -> {
            if (level.water()) {
                water.add(new PathFinder.Column(position.x(), position.z()));
            }
        });
    }

    private void put(LayerBlock block) {
        Vector3Int position = block.getBlock().getPosition();
        NavigableMap<Integer, LayerBlock> column = columns.computeIfAbsent(
                new PathFinder.Column(position.getX(), position.getZ()), key -> new TreeMap<>());
        if (isAir(block)) {
            column.remove(position.getY());
        } else {
            column.put(position.getY(), block);
        }
    }

    private List<LayerBlock> blocksOf(WLayer source, PathFinder.Column chunk) {
        return layerService
                .loadTerrainChunk(source.getWorldId(), source.getLayerDataId(), chunk.x() + ":" + chunk.z())
                .map(LayerChunkData::getBlocks)
                .orElse(List.of())
                .stream()
                .filter(block -> block.getBlock() != null && block.getBlock().getPosition() != null && !isAir(block))
                .toList();
    }

    private PathFinder.Column chunkOf(Vector3Int position) {
        return new PathFinder.Column(
                Math.floorDiv(position.getX(), chunkSize), Math.floorDiv(position.getZ(), chunkSize));
    }

    /** The positions that become visible if a block is removed, the one above was visible before. */
    private static List<Vector3Int> neighbours(Vector3Int position) {
        int x = position.getX();
        int y = position.getY();
        int z = position.getZ();
        return List.of(
                vector(x, y - 1, z),
                vector(x + 1, y, z),
                vector(x - 1, y, z),
                vector(x, y, z + 1),
                vector(x, y, z - 1));
    }

    private static LayerBlock copyTo(LayerBlock source, Vector3Int position) {
        return GroundEditService.block(position, source.getBlock().getBlockTypeId(), source.getGroup());
    }

    private static boolean isAir(LayerBlock block) {
        return StringUtils.isBlank(block.getBlock().getBlockTypeId())
                || BlockUtil.isAirType(block.getBlock().getBlockTypeId());
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
