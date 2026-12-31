package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPlacement;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import de.mhus.nimbus.world.shared.layer.PathFinder.Column;
import de.mhus.nimbus.world.shared.layer.PathFinder.Surface;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainCommit;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Drafts changes of the ground, see {@link EditDraftService}, and undoes committed ones. */
@Service
@RequiredArgsConstructor
public class GroundEditService {

    private static final int MAX_WIDTH = 9;
    private static final int MAX_DISTANCE = 256;

    private final WLayerService layerService;
    private final EditDraftService draftService;
    private final GroundSurveyService surveyService;
    private final WBlockTypeService blockTypeService;
    private final WWorldService worldService;
    private final WLayerTerrainChangeService changeService;
    private final TerrainCommitService commitService;
    private final LayerWriteLock writeLock;

    /**
     * @param drafted blocks in the draft, includes those that close holes next to removed ones
     * @param noBlock  positions to remove that had no block
     * @param infoKept replaced blocks whose metadata was taken over, e.g. server info or the title
     */
    public record EditResult(String layer, int epoch, int drafted, int removed, int noBlock, int infoKept) {}

    /**
     * A place the path leads over.
     *
     * @param y height of the surface block of the path, null for the height of the ground
     */
    public record PathPoint(int x, Integer y, int z) {}

    /**
     * @param layer   GROUND layer, null for the one that forms the ground of the world
     * @param epoch   null for the first one of the layer
     * @param points  at least start and end
     * @param width   without the edge
     * @param block   block type of the path
     * @param edge    block type of a border of one block on both sides, null for none
     * @param preview only calculate the result, change nothing
     */
    @Builder
    public record PathRequest(
            String layer,
            Integer epoch,
            List<PathPoint> points,
            int width,
            String block,
            String edge,
            boolean preview) {}

    /**
     * @param steps          length of the center line
     * @param drafted        blocks in the draft, includes removed ones
     * @param maxCut         how deep the path is cut into the ground
     * @param maxFill        how far the path is raised above the ground
     * @param blockedColumns columns left out because of water, plants or buildings
     * @param corners        surface of the path where it turns or climbs
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PathResult(
            boolean preview,
            String layer,
            int epoch,
            int steps,
            int drafted,
            int maxCut,
            int maxFill,
            int blockedColumns,
            List<BlockPosition> corners) {}

    /** A commit that can be undone, with the area of its blocks. */
    public record ChangeInfo(Instant changedAt, int blocks, int chunks, Bounds bounds) {}

    /**
     * @param restored  blocks set back to the state before the commit
     * @param discarded blocks among them that were changed elsewhere since
     */
    public record UndoResult(String layer, ChangeInfo undone, int restored, int discarded) {}

    /**
     * @param layer   GROUND layer the changes belong to
     * @param changes latest first
     */
    public record History(String layer, List<ChangeInfo> changes) {}

    /** Commits that can be undone. */
    public History listChanges(String worldId, String layerName, Integer epoch) {
        WLayer layer = requireGroundLayer(worldId, layerName, epoch);
        return new History(
                layer.getName(),
                changeService.findCommits(layer.getLayerDataId()).stream()
                        .map(GroundEditService::toInfo)
                        .toList());
    }

    /**
     * Undo the latest commit of a GROUND layer. Calling it again goes one more commit back.
     *
     * @param force undo also if some of the blocks were changed by someone else since,
     *              which discards those later changes
     */
    public UndoResult undo(String worldId, String layerName, Integer epoch, boolean force) {
        WLayer layer = requireGroundLayer(worldId, layerName, epoch);
        return writeLock.call(layer.getWorldId(), layer.getLayerDataId(), () -> undo(layer, force));
    }

    private UndoResult undo(WLayer layer, boolean force) {
        TerrainCommit commit = changeService.findCommits(layer.getLayerDataId()).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no change to undo in " + layer.getName()));
        Map<String, List<TerrainBlockChange>> changes = changeService.loadBlocks(commit.commitId());
        commitService.requireNoDraft(layer, changes);

        Map<String, LayerChunkData> chunks = new HashMap<>();
        int restored = 0;
        int discarded = 0;
        for (Map.Entry<String, List<TerrainBlockChange>> entry : changes.entrySet()) {
            LayerChunkData chunk = layerService
                    .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), entry.getKey())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Chunk " + entry.getKey() + " of layer " + layer.getName() + " does not exist any more"));
            Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
            chunk.getBlocks().stream()
                    .filter(block ->
                            block.getBlock() != null && block.getBlock().getPosition() != null)
                    .forEach(block -> blocks.put(block.getBlock().getPosition(), block));
            for (TerrainBlockChange change : entry.getValue()) {
                LayerBlock current = blocks.get(change.position());
                // Already restored if an earlier commit or undo failed halfway
                if (Objects.equals(current, change.before())) {
                    continue;
                }
                if (!Objects.equals(current, change.after())) {
                    discarded++;
                }
                if (change.before() == null) {
                    blocks.remove(change.position());
                } else {
                    blocks.put(change.position(), change.before());
                }
                restored++;
            }
            chunk.setBlocks(new ArrayList<>(blocks.values()));
            chunks.put(entry.getKey(), chunk);
        }
        if (discarded > 0 && !force) {
            throw new IllegalArgumentException(discarded + " of " + commit.blocks()
                    + " blocks were changed elsewhere since. Use force to discard those changes");
        }

        chunks.forEach((chunkKey, chunk) ->
                layerService.saveTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), chunkKey, chunk));
        changeService.delete(commit.commitId());
        return new UndoResult(layer.getName(), toInfo(commit), restored, discarded);
    }

    private static ChangeInfo toInfo(TerrainCommit commit) {
        return new ChangeInfo(commit.changedAt(), commit.blocks(), commit.chunks(), commit.bounds());
    }

    /**
     * Draft single blocks of the ground.
     *
     * @param layerName GROUND layer, null for the one that forms the ground of the world
     */
    public EditResult editBlocks(
            String worldId, String layerName, Integer epoch, List<BlockPlacement> set, List<BlockPosition> remove) {
        if (set.isEmpty() && remove.isEmpty()) {
            throw new IllegalArgumentException("Nothing to change, pass blocks to set or to remove");
        }
        WLayer layer = requireGroundLayer(worldId, layerName, epoch);
        int draftEpoch = ModelEditService.epochOf(layer, epoch);
        BlockTypeCheck.require(
                blockTypeService,
                worldId,
                set.stream().map(BlockPlacement::blockId).toList());
        ModelEditService.requireDistinct(set, remove);

        GroundTerrain terrain = terrain(layer, draftEpoch);
        int infoKept = 0;
        for (BlockPlacement placement : set) {
            Vector3Int position = ModelEditService.toVector(placement.position());
            LayerBlock block = LayerBlock.builder()
                    .block(ModelEditService.toBlock(placement))
                    .group(StringUtils.trimToNull(placement.group()))
                    .build();
            if (!placement.dropInfo() && ModelEditService.takeOverInfo(terrain.block(position), block)) {
                infoKept++;
            }
            terrain.set(position, block);
        }
        int removed =
                terrain.remove(remove.stream().map(ModelEditService::toVector).toList());
        draftService.write(layer, draftEpoch, null, terrain.changes());
        return new EditResult(
                layer.getName(), draftEpoch, terrain.changes().size(), removed, remove.size() - removed, infoKept);
    }

    /**
     * Draft a path that is embedded in the ground and climbs one block per step at most.
     * Its steps and its transition to the ground next to it become slopes.
     */
    public PathResult drawPath(String worldId, PathRequest request) {
        requireValid(request);
        WLayer layer = requireGroundLayer(worldId, request.layer(), request.epoch());
        int epoch = ModelEditService.epochOf(layer, request.epoch());
        boolean edged = StringUtils.isNotBlank(request.edge());
        List<String> blockTypes = new ArrayList<>(List.of(StringUtils.trimToEmpty(request.block())));
        if (edged) {
            blockTypes.add(request.edge());
        }
        BlockTypeCheck.require(blockTypeService, worldId, blockTypes);

        GroundTerrain terrain = terrain(layer, epoch);
        PathFinder finder = new PathFinder(terrain, request.width(), edged);
        List<Vector3Int> route = findRoute(finder, terrain, request.points());
        Map<Column, Surface> surfaces = finder.widen(route);

        // Decided for all columns before the ground changes
        int planned = surfaces.size();
        surfaces.entrySet()
                .removeIf(entry -> !finder.isPassable(vector(
                        entry.getKey().x(), entry.getValue().y(), entry.getKey().z())));
        int maxCut = 0;
        int maxFill = 0;
        for (Map.Entry<Column, Surface> entry : surfaces.entrySet()) {
            Column column = entry.getKey();
            Surface surface = entry.getValue();
            int height = surface.y() - terrain.ground(column.x(), column.z());
            maxCut = Math.max(maxCut, -height);
            maxFill = Math.max(maxFill, height);
        }
        surfaces.forEach((column, surface) -> terrain.level(
                column.x(),
                surface.y(),
                column.z(),
                block(
                        vector(column.x(), surface.y(), column.z()),
                        surface.edge() ? request.edge() : request.block(),
                        null)));
        new GroundSmoothing(terrain).smooth(surfaces.keySet());
        if (!request.preview()) {
            draftService.write(layer, epoch, null, terrain.changes());
        }
        return new PathResult(
                request.preview(),
                layer.getName(),
                epoch,
                route.size(),
                terrain.changes().size(),
                maxCut,
                maxFill,
                planned - surfaces.size(),
                corners(route));
    }

    private static List<Vector3Int> findRoute(PathFinder finder, GroundTerrain terrain, List<PathPoint> points) {
        List<Vector3Int> stops =
                points.stream().map(point -> resolve(finder, terrain, point)).toList();
        List<Vector3Int> route = new ArrayList<>(List.of(stops.getFirst()));
        for (int index = 1; index < stops.size(); index++) {
            List<Vector3Int> part = finder.findRoute(stops.get(index - 1), stops.get(index));
            route.addAll(part.subList(1, part.size()));
        }
        return route;
    }

    private static Vector3Int resolve(PathFinder finder, GroundTerrain terrain, PathPoint point) {
        String place = point.x() + "," + point.z();
        Integer ground = terrain.ground(point.x(), point.z());
        if (ground == null) {
            throw new IllegalArgumentException("There is no ground or water at " + place);
        }
        Vector3Int position = vector(point.x(), point.y() == null ? ground : point.y(), point.z());
        if (!finder.isPassable(position)) {
            throw new IllegalArgumentException("The path cannot lead over " + place + " at height " + position.getY()
                    + ", the ground is at " + ground + ". Either something stands there or it is more than "
                    + PathFinder.MAX_CUT + " below or " + PathFinder.MAX_FILL + " above the ground");
        }
        return position;
    }

    private static void requireValid(PathRequest request) {
        if (request.points() == null || request.points().size() < 2) {
            throw new IllegalArgumentException("A path needs at least two points");
        }
        if (request.width() < 1 || request.width() > MAX_WIDTH) {
            throw new IllegalArgumentException("width must be 1 to " + MAX_WIDTH + ": " + request.width());
        }
        for (int index = 1; index < request.points().size(); index++) {
            PathPoint from = request.points().get(index - 1);
            PathPoint to = request.points().get(index);
            if (Math.abs(from.x() - to.x()) + Math.abs(from.z() - to.z()) > MAX_DISTANCE) {
                throw new IllegalArgumentException(
                        "Two points are more than " + MAX_DISTANCE + " blocks apart, add some between them");
            }
        }
    }

    /** Positions at which the direction or the slope changes, with start and end. */
    private static List<BlockPosition> corners(List<Vector3Int> route) {
        List<BlockPosition> corners = new ArrayList<>();
        for (int index = 0; index < route.size(); index++) {
            Vector3Int position = route.get(index);
            boolean end = index == 0 || index == route.size() - 1;
            if (end || !difference(route.get(index - 1), position).equals(difference(position, route.get(index + 1)))) {
                corners.add(new BlockPosition(position.getX(), position.getY(), position.getZ()));
            }
        }
        return corners;
    }

    private static Vector3Int difference(Vector3Int from, Vector3Int to) {
        return vector(to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ());
    }

    private GroundTerrain terrain(WLayer layer, int epoch) {
        int chunkSize = worldService
                .getByWorldId(layer.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + layer.getWorldId()))
                .getPublicData()
                .getChunkSize();
        return new GroundTerrain(layer, epoch, chunkSize, layerService, draftService, surveyService);
    }

    /** The named layer, otherwise the topmost base ground of the epoch. */
    public WLayer requireGroundLayer(String worldId, String layerName, Integer epoch) {
        List<WLayer> layers = layerService.findByWorldId(worldId).stream()
                .filter(layer -> layer.getLayerType() == LayerType.GROUND && layer.getLayerDataId() != null)
                .toList();
        WLayer found = layers.stream()
                .filter(layer -> StringUtils.isBlank(layerName)
                        ? layer.isBaseGround()
                                && layer.isEnabled()
                                && (epoch == null
                                        || layer.getEpoches() != null
                                                && layer.getEpoches().contains(epoch))
                        : layer.getName().equals(layerName) || isDetached(layer, layerName, epoch))
                .max(Comparator.comparing((WLayer layer) -> isDetached(layer, layerName, epoch))
                        .thenComparingInt(WLayer::getOrder))
                .orElseThrow(() -> new IllegalArgumentException(
                        (StringUtils.isBlank(layerName) ? "No base ground" : "Not a GROUND layer: " + layerName)
                                + ". GROUND layers of " + worldId + ": "
                                + layers.stream().map(WLayer::getName).collect(Collectors.joining(", "))));
        ModelEditService.requireEpoch(found, epoch);
        return found;
    }

    /** Names mean the layer of the epoch, e.g. "flora" the one that was detached from it for this epoch. */
    private static boolean isDetached(WLayer layer, String layerName, Integer epoch) {
        return epoch != null
                && layerName != null
                && layerName.equals(layer.getOrigin())
                && layer.getEpoches() != null
                && layer.getEpoches().contains(epoch);
    }

    /** The epoch drafts of a layer belong to, by default the first one of the layer. */
    public int epochOf(WLayer layer, Integer epoch) {
        return ModelEditService.epochOf(layer, epoch);
    }

    static LayerBlock block(Vector3Int position, String blockId, String group) {
        return LayerBlock.builder()
                .block(Block.builder().position(position).blockTypeId(blockId).build())
                .group(group)
                .build();
    }

    private static Vector3Int vector(int x, int y, int z) {
        return Vector3Int.builder().x(x).y(y).z(z).build();
    }
}
