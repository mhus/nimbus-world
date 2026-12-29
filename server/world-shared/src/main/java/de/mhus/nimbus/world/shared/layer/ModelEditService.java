package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.ModelSitePlanner.Footprint;
import de.mhus.nimbus.world.shared.layer.WLayerModelChange.Action;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds prefabs and places, moves, changes and removes models in the MODEL layers
 * of a world. Every change is written to the terrain immediately. All positions
 * are world coordinates. The last changes can be undone.
 */
@Service
@RequiredArgsConstructor
public class ModelEditService {

    private static final int FIRST_ORDER = 100;
    private static final int MAX_ROTATION = 3;
    private static final int MAX_FOUNDATION_DEPTH = 32;

    private final WLayerService layerService;
    private final LayerModelResolver modelResolver;
    private final WBlockTypeService blockTypeService;
    private final WLayerModelChangeService changeService;
    private final ModelSitePlanner sitePlanner;

    /** Outermost visible blocks of a model, both inclusive. */
    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    /**
     * State of a model after a change.
     *
     * @param bounds       null without visible blocks
     * @param hiddenBlocks blocks that cannot be seen because a layer above has a block at the
     *                     same position, by layer name, null if there are none
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ModelState(
            String name,
            String prefab,
            int x,
            int y,
            int z,
            int rotation,
            Bounds bounds,
            int changedChunks,
            Map<String, Integer> hiddenBlocks) {}

    /**
     * Where and how to place a prefab.
     *
     * @param prefab     name in the region collection of the world or {@code worldId/name}
     * @param name       name of the new model, null to derive it from the prefab
     * @param y          null to put the lowest blocks on the highest ground below them
     * @param epoch      epoch in which the model has to be visible, null to accept any
     * @param foundation block type that fills the gaps down to the ground, null for none
     * @param preview    only calculate the result, change nothing
     */
    @Builder
    public record PlaceRequest(
            String prefab,
            String name,
            int x,
            Integer y,
            int z,
            int rotation,
            Integer epoch,
            String foundation,
            boolean preview) {}

    /**
     * Ground below a placed model.
     *
     * @param minGround            lowest ground below the model, null without any ground
     * @param maxGround            highest ground below the model, null without any ground
     * @param foundationBlocks     blocks added to close the gaps
     * @param openBlocks           blocks of air left between the model and the ground
     * @param columnsWithoutGround columns below which there is no ground at all
     * @param waterColumns         columns below which the ground is covered by water
     * @param coveredBlocks        blocks of other models in the same layer that are replaced
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Site(
            Integer minGround,
            Integer maxGround,
            int foundationBlocks,
            int openBlocks,
            int columnsWithoutGround,
            int waterColumns,
            int coveredBlocks) {}

    /**
     * @param preview true if nothing was changed
     */
    public record PlaceResult(boolean preview, ModelState model, Site site) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ModelInfo(
            String name,
            String title,
            String prefab,
            int x,
            int y,
            int z,
            int rotation,
            int order,
            Integer sizeX,
            Integer sizeY,
            Integer sizeZ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PrefabInfo(
            String prefab, String title, String kind, String style, int sizeX, int sizeY, int sizeZ, String license) {}

    /**
     * @param kinds  all kinds of the region, only if nothing was found
     * @param styles all styles of the region, only if nothing was found
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PrefabListing(int total, List<PrefabInfo> prefabs, Set<String> kinds, Set<String> styles) {}

    /** Search criteria, null values are ignored. */
    public record PrefabFilter(String text, String kind, String style, Integer maxFootprint, Integer maxHeight) {}

    public record BlockPosition(int x, int y, int z) {}

    /** Block to set, facing the given direction in the world. */
    public record BlockPlacement(BlockPosition position, String blockId, Double pitch, Double yaw, String group) {}

    /**
     * @param notInModel number of positions to remove at which the model has no block
     */
    public record EditResult(ModelState model, int set, int removed, int notInModel) {}

    /** A change that can be undone. */
    public record ChangeInfo(String model, WLayerModelChange.Action action, Instant changedAt) {}

    /**
     * @param model state after the undo, null if the model does not exist any more
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UndoResult(ChangeInfo undone, ModelState model) {}

    /** Models of a layer in the order they are drawn. */
    public List<ModelInfo> listModels(String worldId, String layerName) {
        return layerService
                .listModelSummaries(requireModelLayer(worldId, layerName).getLayerDataId())
                .stream()
                .map(ModelEditService::toInfo)
                .toList();
    }

    /** Search the prefabs in the region collection of a world. */
    public PrefabListing searchPrefabs(String worldId, PrefabFilter filter, int limit) {
        String collection = regionCollectionOf(worldId);
        List<WLayerModel> all = layerService.findByWorldId(collection).stream()
                .filter(layer -> layer.getLayerType() == LayerType.MODEL && layer.getLayerDataId() != null)
                .flatMap(layer -> layerService.listModelSummaries(layer.getLayerDataId()).stream())
                .toList();
        List<PrefabInfo> found = all.stream()
                .filter(model -> matches(model, filter))
                .map(ModelEditService::toPrefabInfo)
                .sorted(Comparator.comparing(PrefabInfo::prefab))
                .toList();
        boolean empty = found.isEmpty();
        return new PrefabListing(
                found.size(),
                found.stream().limit(limit).toList(),
                empty ? parameterValues(all, "kind") : null,
                empty ? parameterValues(all, "style") : null);
    }

    /**
     * Place a prefab in a layer, on the ground if no height is given.
     */
    @Transactional
    public PlaceResult place(String worldId, String layerName, PlaceRequest request) {
        WLayer layer = requireModelLayer(worldId, layerName);
        requireEpoch(layer, request.epoch());
        requireRotation(request.rotation());
        if (StringUtils.isNotBlank(request.foundation())) {
            requireBlockTypes(worldId, Set.of(request.foundation()));
        }
        WLayerModel model = newModel(layer, request);
        if (boundsOf(modelResolver.resolveWorldBlocks(model)) == null) {
            throw new IllegalArgumentException("Prefab not found or without blocks: " + model.getReferenceModelId());
        }

        Footprint footprint = sitePlanner.measure(layer, request.epoch(), modelResolver.resolveWorldBlocks(model));
        if (request.y() == null) {
            if (footprint.maxGround() == null) {
                throw new IllegalArgumentException("There is no ground at this place, pass y");
            }
            int lift = footprint.maxGround() + 1 - footprint.lowestY();
            model.setMountY(model.getMountY() + lift);
            footprint = new Footprint(footprint.lowestY() + lift, footprint.columns(), footprint.ground());
        }
        List<Vector3Int> gaps = footprint.gaps();
        int foundationBlocks = 0;
        if (StringUtils.isNotBlank(request.foundation())) {
            requireFoundationDepth(footprint);
            model.setContent(foundation(model, gaps, request.foundation()));
            foundationBlocks = gaps.size();
        }

        Collection<LayerBlock> blocks = modelResolver.resolveWorldBlocks(model);
        Site site = new Site(
                footprint.minGround(),
                footprint.maxGround(),
                foundationBlocks,
                gaps.size() - foundationBlocks,
                footprint.columnsWithoutGround(),
                footprint.waterColumns(),
                sitePlanner.countCoveredBlocks(layer, blocks));
        if (request.preview()) {
            return new PlaceResult(true, toState(layer, model, 0), site);
        }
        model.touchCreate();
        WLayerModel saved = layerService.saveModel(model);
        changeService.record(Action.PLACE, null, saved);
        return new PlaceResult(false, writeToTerrain(layer, saved), site);
    }

    private WLayerModel newModel(WLayer layer, PlaceRequest request) {
        if (StringUtils.isBlank(request.prefab())) {
            throw new IllegalArgumentException("prefab is required");
        }
        String reference = request.prefab().contains("/")
                ? request.prefab()
                : regionCollectionOf(layer.getWorldId()) + "/" + request.prefab();
        String prefabName = StringUtils.substringAfterLast(reference, "/");
        List<WLayerModel> models = layerService.listModelSummaries(layer.getLayerDataId());
        return WLayerModel.builder()
                .worldId(layer.getWorldId())
                .layerDataId(layer.getLayerDataId())
                .name(StringUtils.isBlank(request.name()) ? freeName(prefabName, models) : request.name())
                .title(prefabName)
                .referenceModelId(reference)
                .mountX(request.x())
                .mountY(request.y() == null ? 0 : request.y())
                .mountZ(request.z())
                .rotation(request.rotation())
                .order(nextOrder(models))
                .build();
    }

    private static void requireFoundationDepth(Footprint footprint) {
        if (footprint.minGround() != null && footprint.lowestY() - footprint.minGround() - 1 > MAX_FOUNDATION_DEPTH) {
            throw new IllegalArgumentException("The foundation would be deeper than " + MAX_FOUNDATION_DEPTH
                    + " blocks, the ground reaches from " + footprint.minGround() + " to " + footprint.maxGround()
                    + ". Choose a flatter place with ground_survey");
        }
    }

    private static List<LayerBlock> foundation(WLayerModel model, List<Vector3Int> positions, String blockId) {
        ModelTransform transform = ModelTransform.of(model);
        return positions.stream()
                .map(position -> LayerBlock.builder()
                        .block(Block.builder()
                                .position(transform.toLocal(position))
                                .blockTypeId(blockId)
                                .build())
                        .build())
                .toList();
    }

    /**
     * Move and rotate a model. Null keeps the current value.
     */
    @Transactional
    public ModelState move(
            String worldId, String layerName, String name, Integer x, Integer y, Integer z, Integer rotation) {
        if (rotation != null) {
            requireRotation(rotation);
        }
        WLayer layer = requireModelLayer(worldId, layerName);
        WLayerModel summary = requireModel(layer, name);
        return writeToTerrain(layer, update(Action.MOVE, summary, model -> {
            model.setMountX(x == null ? model.getMountX() : x);
            model.setMountY(y == null ? model.getMountY() : y);
            model.setMountZ(z == null ? model.getMountZ() : z);
            model.setRotation(rotation == null ? model.getRotation() : rotation);
        }));
    }

    /** Remove a model and its blocks from the world. */
    @Transactional
    public void remove(String worldId, String layerName, String name) {
        WLayerModel before = load(requireModel(requireModelLayer(worldId, layerName), name));
        layerService.removeModel(before.getId(), true);
        changeService.record(Action.REMOVE, before, null);
    }

    /**
     * Changes that can be undone, latest first.
     *
     * @param name only changes of this model, null for all of the layer
     */
    public List<ChangeInfo> listChanges(String worldId, String layerName, String name) {
        return changeService.findChanges(requireModelLayer(worldId, layerName).getLayerDataId(), name).stream()
                .map(ModelEditService::toInfo)
                .toList();
    }

    /**
     * Undo the latest change of a layer or of one of its models. Calling it again
     * goes one more change back.
     *
     * @param name  only changes of this model, null for all of the layer
     * @param force undo also if the model was changed by someone else since, which
     *              discards that later change
     */
    @Transactional
    public UndoResult undo(String worldId, String layerName, String name, boolean force) {
        WLayer layer = requireModelLayer(worldId, layerName);
        WLayerModelChange change = changeService
                .findLatest(layer.getLayerDataId(), name)
                .orElseThrow(() -> new IllegalArgumentException("There is no change to undo"));
        WLayerModel current =
                layerService.findModelSummaryById(change.getModelId()).orElse(null);
        if (!force && !isStateAfter(change, current)) {
            throw new IllegalArgumentException("Model " + change.getModelName()
                    + " was changed elsewhere since, e.g. in the editor. Use force to discard that change");
        }

        ModelState state = null;
        if (change.getBefore() != null) {
            state = writeToTerrain(layer, restore(change.getBefore(), current));
        } else if (current != null) {
            layerService.removeModel(current.getId(), true);
        }
        changeService.delete(change);
        return new UndoResult(toInfo(change), state);
    }

    /**
     * Save an earlier state under its original id and with its original timestamp,
     * so that the change before it can be undone as well.
     */
    private WLayerModel restore(WLayerModel before, WLayerModel current) {
        if (current == null
                && layerService.existsModelByLayerDataIdAndName(before.getLayerDataId(), before.getName())) {
            throw new IllegalArgumentException("The name is used by another model now: " + before.getName());
        }
        before.setTerrainChunks(current == null ? new ArrayList<>() : current.getTerrainChunks());
        return layerService.saveModel(before);
    }

    private static boolean isStateAfter(WLayerModelChange change, WLayerModel current) {
        Instant expected = change.getUpdatedAtAfter();
        if (expected == null || current == null) {
            return expected == null && current == null;
        }
        // The database stores milliseconds only
        return current.getUpdatedAt() != null
                && expected.toEpochMilli() == current.getUpdatedAt().toEpochMilli();
    }

    private static ChangeInfo toInfo(WLayerModelChange change) {
        return new ChangeInfo(change.getModelName(), change.getAction(), change.getCreatedAt());
    }

    /**
     * Set and remove blocks of a model. The prefab of the model is not changed: its
     * blocks are covered by own blocks, removed ones by air.
     */
    @Transactional
    public EditResult editBlocks(
            String worldId, String layerName, String name, List<BlockPlacement> set, List<BlockPosition> remove) {
        if (set.isEmpty() && remove.isEmpty()) {
            throw new IllegalArgumentException("Nothing to change, pass blocks to set or to remove");
        }
        WLayer layer = requireModelLayer(worldId, layerName);
        WLayerModel summary = requireModel(layer, name);
        requireBlockTypes(
                worldId,
                set.stream()
                        .map(placement -> StringUtils.trimToEmpty(placement.blockId()))
                        .toList());
        requireDistinct(set, remove);

        ModelTransform transform = ModelTransform.of(summary);
        Map<Vector3Int, LayerBlock> prefabBlocks = modelResolver.resolveReferencedBlocks(summary);
        int[] removed = {0};
        WLayerModel saved = update(Action.EDIT, summary, model -> {
            Map<Vector3Int, LayerBlock> content = new LinkedHashMap<>();
            Stream.ofNullable(model.getContent())
                    .flatMap(Collection::stream)
                    .filter(block ->
                            block.getBlock() != null && block.getBlock().getPosition() != null)
                    .forEach(block -> content.put(block.getBlock().getPosition(), block));

            for (BlockPlacement placement : set) {
                Block block = transform.toLocal(toBlock(placement));
                content.put(
                        block.getPosition(),
                        LayerBlock.builder()
                                .block(block)
                                .group(StringUtils.trimToNull(placement.group()))
                                .build());
            }
            for (BlockPosition position : remove) {
                if (removeBlock(content, prefabBlocks, transform.toLocal(toVector(position)))) {
                    removed[0]++;
                }
            }
            model.setContent(new ArrayList<>(content.values()));
        });
        return new EditResult(writeToTerrain(layer, saved), set.size(), removed[0], remove.size() - removed[0]);
    }

    /** @return false if the model shows no block at the position */
    private static boolean removeBlock(
            Map<Vector3Int, LayerBlock> content, Map<Vector3Int, LayerBlock> prefabBlocks, Vector3Int position) {
        LayerBlock prefabBlock = prefabBlocks.get(position);
        LayerBlock visible = content.getOrDefault(position, prefabBlock);
        if (visible == null || isAir(visible)) {
            return false;
        }
        if (prefabBlock == null || isAir(prefabBlock)) {
            content.remove(position);
        } else {
            content.put(
                    position,
                    LayerBlock.builder()
                            .block(Block.builder()
                                    .position(position)
                                    .blockTypeId(BlockUtil.AIR_BLOCK_TYPE)
                                    .build())
                            .build());
        }
        return true;
    }

    private WLayerModel update(Action action, WLayerModel summary, Consumer<WLayerModel> change) {
        WLayerModel before = load(summary);
        WLayerModel after = layerService.updateModel(summary.getId(), change).orElseThrow(() -> notFound(summary));
        changeService.record(action, before, after);
        return after;
    }

    private WLayerModel load(WLayerModel summary) {
        return layerService.loadModelById(summary.getId()).orElseThrow(() -> notFound(summary));
    }

    private static IllegalArgumentException notFound(WLayerModel summary) {
        return new IllegalArgumentException("Model not found: " + summary.getName());
    }

    private ModelState writeToTerrain(WLayer layer, WLayerModel model) {
        return toState(layer, model, layerService.transferModelToTerrain(model.getId(), true));
    }

    private ModelState toState(WLayer layer, WLayerModel model, int changedChunks) {
        Collection<LayerBlock> blocks = modelResolver.resolveWorldBlocks(model);
        Map<String, Integer> hidden = sitePlanner.findHiddenBlocks(layer, blocks);
        return new ModelState(
                model.getName(),
                model.getReferenceModelId(),
                model.getMountX(),
                model.getMountY(),
                model.getMountZ(),
                model.getRotation(),
                boundsOf(blocks),
                changedChunks,
                hidden.isEmpty() ? null : hidden);
    }

    private static Bounds boundsOf(Collection<LayerBlock> blocks) {
        List<Vector3Int> positions = blocks.stream()
                .filter(block -> !isAir(block))
                .map(block -> block.getBlock().getPosition())
                .toList();
        if (positions.isEmpty()) {
            return null;
        }
        var x = positions.stream().mapToInt(Vector3Int::getX).summaryStatistics();
        var y = positions.stream().mapToInt(Vector3Int::getY).summaryStatistics();
        var z = positions.stream().mapToInt(Vector3Int::getZ).summaryStatistics();
        return new Bounds(x.getMin(), y.getMin(), z.getMin(), x.getMax(), y.getMax(), z.getMax());
    }

    private WLayer requireModelLayer(String worldId, String layerName) {
        if (parse(worldId).isCollection()) {
            throw new IllegalArgumentException("Models are placed in worlds, not in the collection " + worldId);
        }
        WLayer layer = layerService.findByWorldIdAndName(worldId, layerName).orElse(null);
        if (layer == null || layer.getLayerType() != LayerType.MODEL || layer.getLayerDataId() == null) {
            String available = layerService.findByWorldId(worldId).stream()
                    .filter(candidate -> candidate.getLayerType() == LayerType.MODEL)
                    .map(WLayer::getName)
                    .collect(Collectors.joining(", "));
            throw new IllegalArgumentException(
                    "Not a MODEL layer: " + layerName + ". MODEL layers of " + worldId + ": " + available);
        }
        return layer;
    }

    private static void requireEpoch(WLayer layer, Integer epoch) {
        if (epoch != null && (layer.getEpoches() == null || !layer.getEpoches().contains(epoch))) {
            throw new IllegalArgumentException("Layer " + layer.getName() + " is not visible in epoch " + epoch
                    + ", only in " + layer.getEpoches());
        }
    }

    private WLayerModel requireModel(WLayer layer, String name) {
        return layerService
                .findModelSummaryByLayerDataIdAndName(layer.getLayerDataId(), name)
                .orElseThrow(() ->
                        new IllegalArgumentException("Model not found in layer " + layer.getName() + ": " + name));
    }

    private void requireBlockTypes(String worldId, Collection<String> blockIds) {
        WorldId world = parse(worldId);
        Set<String> unknown = new TreeSet<>(blockIds);
        if (unknown.stream().anyMatch(BlockUtil::isAirType)) {
            throw new IllegalArgumentException("Blocks to set need a blockId other than air, use remove for air");
        }
        unknown.removeIf(id -> blockTypeService.findByBlockId(world, id).isPresent());
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown block types: " + String.join(", ", unknown));
        }
    }

    private static void requireDistinct(List<BlockPlacement> set, List<BlockPosition> remove) {
        Map<BlockPosition, Integer> positions = new HashMap<>();
        Stream.concat(set.stream().map(BlockPlacement::position), remove.stream())
                .forEach(position -> positions.merge(position, 1, Integer::sum));
        positions.forEach((position, count) -> {
            if (count > 1) {
                throw new IllegalArgumentException("Position is used more than once: " + position);
            }
        });
    }

    private static void requireRotation(int rotation) {
        if (rotation < 0 || rotation > MAX_ROTATION) {
            throw new IllegalArgumentException("rotation must be 0 to 3 (steps of 90 degrees): " + rotation);
        }
    }

    private static WorldId parse(String worldId) {
        return WorldId.of(worldId).orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId));
    }

    private static String regionCollectionOf(String worldId) {
        return parse(worldId).toRegionCollection().getId();
    }

    private static String freeName(String base, List<WLayerModel> models) {
        Set<String> names = models.stream().map(WLayerModel::getName).collect(Collectors.toSet());
        String name = base;
        for (int number = 2; names.contains(name); number++) {
            name = base + "-" + number;
        }
        return name;
    }

    /** New models are drawn above the existing ones. */
    private static int nextOrder(List<WLayerModel> models) {
        return Math.max(
                FIRST_ORDER,
                models.stream().mapToInt(WLayerModel::getOrder).max().orElse(0) + 1);
    }

    private static boolean matches(WLayerModel model, PrefabFilter filter) {
        return (StringUtils.isBlank(filter.text())
                        || containsIgnoreCase(model.getName(), filter.text())
                        || containsIgnoreCase(model.getTitle(), filter.text()))
                && (StringUtils.isBlank(filter.kind()) || filter.kind().equalsIgnoreCase(parameter(model, "kind")))
                && (StringUtils.isBlank(filter.style()) || filter.style().equalsIgnoreCase(parameter(model, "style")))
                && (filter.maxFootprint() == null
                        || Math.max(model.getSizeX(), model.getSizeZ()) <= filter.maxFootprint())
                && (filter.maxHeight() == null || model.getSizeY() <= filter.maxHeight());
    }

    private static boolean containsIgnoreCase(String value, String text) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
    }

    private static String parameter(WLayerModel model, String name) {
        return model.getParameters() == null ? null : model.getParameters().get(name);
    }

    private static Set<String> parameterValues(List<WLayerModel> models, String name) {
        return models.stream()
                .map(model -> parameter(model, name))
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static PrefabInfo toPrefabInfo(WLayerModel model) {
        return new PrefabInfo(
                model.getName(),
                model.getTitle(),
                parameter(model, "kind"),
                parameter(model, "style"),
                model.getSizeX(),
                model.getSizeY(),
                model.getSizeZ(),
                model.getLicenseType());
    }

    /** The stored size covers own blocks only, so it says nothing about a model with a prefab. */
    private static ModelInfo toInfo(WLayerModel model) {
        boolean own = StringUtils.isBlank(model.getReferenceModelId());
        return new ModelInfo(
                model.getName(),
                model.getTitle(),
                model.getReferenceModelId(),
                model.getMountX(),
                model.getMountY(),
                model.getMountZ(),
                model.getRotation(),
                model.getOrder(),
                own ? model.getSizeX() : null,
                own ? model.getSizeY() : null,
                own ? model.getSizeZ() : null);
    }

    private static Block toBlock(BlockPlacement placement) {
        boolean directed = placement.pitch() != null || placement.yaw() != null;
        return Block.builder()
                .position(toVector(placement.position()))
                .blockTypeId(placement.blockId())
                .rotation(
                        directed
                                ? RotationXY.builder()
                                        .x(placement.pitch() == null ? 0 : placement.pitch())
                                        .y(placement.yaw() == null ? 0 : placement.yaw())
                                        .build()
                                : null)
                .build();
    }

    private static Vector3Int toVector(BlockPosition position) {
        return Vector3Int.builder()
                .x(position.x())
                .y(position.y())
                .z(position.z())
                .build();
    }

    private static boolean isAir(LayerBlock layerBlock) {
        return BlockUtil.isAirType(layerBlock.getBlock().getBlockTypeId());
    }
}
