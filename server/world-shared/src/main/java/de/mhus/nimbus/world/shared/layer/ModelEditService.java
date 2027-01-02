package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.ModelSitePlanner.Footprint;
import de.mhus.nimbus.world.shared.layer.WLayerModelChange.Action;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Supplier;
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

    /** Parameter of a model that must not appear on maps, e.g. the place of a puzzle. */
    private static final String MAP_PARAMETER = "map";

    private static final String HIDDEN = "hidden";
    private static final int FIRST_ORDER = 100;
    private static final int MAX_ROTATION = 3;
    private static final int MAX_FOUNDATION_DEPTH = 32;

    private final WLayerService layerService;
    private final LayerModelResolver modelResolver;
    private final WBlockTypeService blockTypeService;
    private final WLayerModelChangeService changeService;
    private final ModelSitePlanner sitePlanner;
    private final EditDraftService draftService;
    private final LayerWriteLock writeLock;

    /** Outermost visible blocks of a model, both inclusive. */
    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    /**
     * State of a model after a change.
     *
     * @param bounds       null without visible blocks
     * @param changedChunks chunks written into the layer, 0 for a draft
     * @param pendingBlocks blocks that wait for a commit, null if there are none
     * @param hiddenBlocks blocks that cannot be seen after a commit because a layer above has
     *                     a block at the same position, by layer name, null if there are none
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ModelState(
            String name,
            String prefab,
            Integer x,
            Integer y,
            Integer z,
            Integer rotation,
            Bounds bounds,
            int changedChunks,
            Integer pendingBlocks,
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
            Integer sizeZ,
            Boolean hiddenOnMap) {}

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

    /**
     * Block to set, facing the given direction in the world.
     *
     * @param extent   null for the shape of the block type
     * @param dropInfo do not take over the metadata of the block that is replaced, e.g. its server info
     */
    public record BlockPlacement(
            BlockPosition position,
            String blockId,
            Double pitch,
            Double yaw,
            String group,
            VerticalExtent extent,
            boolean dropInfo) {

        public BlockPlacement(BlockPosition position, String blockId, Double pitch, Double yaw, String group) {
            this(position, blockId, pitch, yaw, group, null, false);
        }
    }

    /**
     * Part of the height a block fills, for slabs and trapdoors.
     *
     * @param low  lower side, 0 is the bottom of the position
     * @param high upper side, 1 is the top of the position
     */
    public record VerticalExtent(double low, double high) {

        private static final int CORNERS = 8;

        public VerticalExtent {
            if (low < 0 || high > 1 || low >= high) {
                throw new IllegalArgumentException("Expected 0 <= low < high <= 1 but got " + low + " and " + high);
            }
        }

        /** x, y, z for the 4 lower and then the 4 upper corners. */
        public List<Float> toOffsets() {
            List<Float> offsets = new ArrayList<>(CORNERS * 3);
            for (int corner = 0; corner < CORNERS; corner++) {
                offsets.add(0f);
                offsets.add((float) (corner < CORNERS / 2 ? low : high - 1));
                offsets.add(0f);
            }
            return offsets;
        }
    }

    /**
     * @param notInModel number of positions to remove at which the model has no block
     * @param infoKept   replaced blocks whose metadata was taken over, e.g. server info or the title
     */
    public record EditResult(ModelState model, int set, int removed, int notInModel, int infoKept) {}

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
     * Draft a prefab in a layer, on the ground if no height is given. The first commit
     * creates the model with the blocks of the prefab.
     */
    @Transactional
    public PlaceResult place(String worldId, String layerName, PlaceRequest request) {
        WLayer layer = requireModelLayer(worldId, layerName);
        requireEpoch(layer, request.epoch());
        requireRotation(request.rotation());
        if (StringUtils.isNotBlank(request.foundation())) {
            BlockTypeCheck.require(blockTypeService, worldId, Set.of(request.foundation()));
        }
        int epoch = epochOf(layer, request.epoch());
        Map<String, List<LayerBlock>> drafts = draftService.findBlocksByModel(layer, epoch);
        WLayerModel model = newModel(layer, request, drafts.keySet());
        if (boundsOf(modelResolver.resolveWorldBlocks(model)) == null) {
            throw new IllegalArgumentException("Prefab not found or without blocks: " + model.getReferenceModelId());
        }

        Footprint footprint = sitePlanner.measure(layer, epoch, modelResolver.resolveWorldBlocks(model));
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

        List<LayerBlock> blocks = modelResolver.resolveWorldBlocks(model).stream()
                .filter(block -> !isAir(block))
                .toList();
        Site site = new Site(
                footprint.minGround(),
                footprint.maxGround(),
                foundationBlocks,
                gaps.size() - foundationBlocks,
                footprint.columnsWithoutGround(),
                footprint.waterColumns(),
                countCoveredBlocks(layer, blocks, drafts.values()));
        ModelState state = toState(layer, model, blocks, 0, request.preview() ? null : blocks.size());
        if (!request.preview()) {
            draftService.write(layer, epoch, model.getName(), blocks);
        }
        return new PlaceResult(request.preview(), state, site);
    }

    /** Positions used by other models of the layer, committed or not. */
    private int countCoveredBlocks(WLayer layer, List<LayerBlock> blocks, Collection<List<LayerBlock>> drafts) {
        Set<Vector3Int> covered = new HashSet<>();
        drafts.stream()
                .flatMap(Collection::stream)
                .filter(block -> !isAir(block))
                .forEach(block -> covered.add(block.getBlock().getPosition()));
        covered.retainAll(
                blocks.stream().map(block -> block.getBlock().getPosition()).toList());
        covered.addAll(sitePlanner.findCoveredPositions(layer, blocks));
        return covered.size();
    }

    private WLayerModel newModel(WLayer layer, PlaceRequest request, Set<String> draftNames) {
        if (StringUtils.isBlank(request.prefab())) {
            throw new IllegalArgumentException("prefab is required");
        }
        String reference = request.prefab().contains("/")
                ? request.prefab()
                : regionCollectionOf(layer.getWorldId()) + "/" + request.prefab();
        String prefabName = StringUtils.substringAfterLast(reference, "/");
        Set<String> names = usedNames(layer, draftNames);
        requireUnusedName(request.name(), names);
        return WLayerModel.builder()
                .worldId(layer.getWorldId())
                .layerDataId(layer.getLayerDataId())
                .name(StringUtils.isBlank(request.name()) ? freeName(prefabName, names) : request.name())
                .title(prefabName)
                .referenceModelId(reference)
                .mountX(request.x())
                .mountY(request.y() == null ? 0 : request.y())
                .mountZ(request.z())
                .rotation(request.rotation())
                .build();
    }

    /** Names of the models of a layer, committed or not. */
    private Set<String> usedNames(WLayer layer, Set<String> draftNames) {
        Set<String> names = new HashSet<>(draftNames);
        layerService.listModelSummaries(layer.getLayerDataId()).forEach(model -> names.add(model.getName()));
        return names;
    }

    /** The name may have been given to another model since, after a rename or a removal. */
    private void requireNameOfUndo(WLayer layer, WLayerModel before) {
        findModel(layer, before.getName())
                .filter(model -> !model.getId().equals(before.getId()))
                .ifPresent(model -> {
                    throw new IllegalArgumentException("Another model has the name " + before.getName()
                            + " now. Rename it with model_rename first");
                });
    }

    private static void requireUnusedName(String name, Set<String> usedNames) {
        if (StringUtils.isNotBlank(name) && usedNames.contains(name)) {
            throw new IllegalArgumentException("The layer has a model or draft of this name already: " + name
                    + ". Choose another name or drop the draft with draft_discard");
        }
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
        return locked(
                layer,
                () -> writeToTerrain(layer, update(Action.MOVE, requireCommittedModel(layer, name), model -> {
                    model.setMountX(x == null ? model.getMountX() : x);
                    model.setMountY(y == null ? model.getMountY() : y);
                    model.setMountZ(z == null ? model.getMountZ() : z);
                    model.setRotation(rotation == null ? model.getRotation() : rotation);
                })));
    }

    /**
     * Rename a model together with its drafts, or a draft that is not committed yet.
     *
     * @return number of renamed blocks in drafts
     */
    @Transactional
    public int rename(String worldId, String layerName, String name, String newName) {
        WLayer layer = requireModelLayer(worldId, layerName);
        return locked(layer, () -> rename(layer, name, newName));
    }

    private int rename(WLayer layer, String name, String newName) {
        List<Integer> epoches = epochesOf(layer);
        for (int epoch : epoches) {
            requireNewName(layer, epoch, newName);
        }
        int drafted = 0;
        for (int epoch : epoches) {
            int blocks = draftService.findBlocks(layer, epoch, name).size();
            if (blocks > 0) {
                draftService.rename(layer, epoch, name, newName);
                drafted += blocks;
            }
        }
        Optional<WLayerModel> model = drafted == 0 ? Optional.of(requireModel(layer, name)) : findModel(layer, name);
        model.ifPresent(summary -> writeToTerrain(layer, update(Action.RENAME, summary, renamed -> {
            if (name.equals(renamed.getTitle())) {
                renamed.setTitle(newName);
            }
            renamed.setName(newName);
        })));
        return drafted;
    }

    /** Keep a secret off the map, or show it again. Counts for maps that are generated afterwards. */
    @Transactional
    public ModelInfo setHiddenOnMap(String worldId, String layerName, String name, boolean hidden) {
        WLayerModel summary = requireCommittedModel(requireModelLayer(worldId, layerName), name);
        return layerService
                .updateModel(summary.getId(), model -> {
                    Map<String, String> parameters =
                            model.getParameters() == null ? new HashMap<>() : new HashMap<>(model.getParameters());
                    if (hidden) {
                        parameters.put(MAP_PARAMETER, HIDDEN);
                    } else {
                        parameters.remove(MAP_PARAMETER);
                    }
                    model.setParameters(parameters);
                })
                .map(ModelEditService::toInfo)
                .orElseThrow(() -> new IllegalArgumentException("Model not found: " + name));
    }

    /** Columns of all models that are kept off the map. */
    @Transactional(readOnly = true)
    public Set<GroundColumn> findColumnsHiddenOnMap(String worldId) {
        return layerService.findLayersByWorld(worldId).stream()
                .filter(layer -> layer.getLayerType() == LayerType.MODEL)
                .flatMap(layer -> layerService.listModelSummaries(layer.getLayerDataId()).stream())
                .filter(ModelEditService::isHiddenOnMap)
                .flatMap(summary -> modelResolver.resolveWorldBlocks(load(summary)).stream())
                .map(block -> block.getBlock().getPosition())
                .map(position -> new GroundColumn(position.getX(), position.getZ()))
                .collect(Collectors.toSet());
    }

    /** Remove a model and its blocks from the world. */
    @Transactional
    public void remove(String worldId, String layerName, String name) {
        WLayer layer = requireModelLayer(worldId, layerName);
        locked(layer, () -> {
            WLayerModel before = load(requireCommittedModel(layer, name));
            layerService.removeModel(before.getId(), true);
            changeService.record(Action.REMOVE, before, null);
            return null;
        });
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
        return locked(layer, () -> undo(layer, name, force));
    }

    private UndoResult undo(WLayer layer, String name, boolean force) {
        WLayerModelChange change = changeService
                .findLatest(layer.getLayerDataId(), name)
                .orElseThrow(() -> new IllegalArgumentException("There is no change to undo"));
        requireNoDraft(layer, change.getModelName());
        WLayerModel current =
                layerService.findModelSummaryById(change.getModelId()).orElse(null);
        if (!force && !isStateAfter(change, current)) {
            throw new IllegalArgumentException("Model " + change.getModelName()
                    + " was changed elsewhere since, e.g. in the editor. Use force to discard that change");
        }

        ModelState state = null;
        if (change.getBefore() != null) {
            requireNameOfUndo(layer, change.getBefore());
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
     * Draft changes of the blocks of a model or of a draft, see
     * {@link #editBlocks(String, String, String, boolean, Map, Set, Integer)}.
     */
    @Transactional
    public EditResult editBlocks(
            String worldId,
            String layerName,
            String name,
            boolean create,
            List<BlockPlacement> set,
            List<BlockPosition> remove,
            Integer epoch) {
        requireDistinct(set, remove);
        Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        set.forEach(placement -> blocks.put(toVector(placement.position()), toLayerBlock(placement)));
        Set<Vector3Int> removed = new LinkedHashSet<>();
        remove.forEach(position -> removed.add(toVector(position)));
        Set<Vector3Int> keepInfo = set.stream()
                .filter(placement -> !placement.dropInfo())
                .map(placement -> toVector(placement.position()))
                .collect(Collectors.toSet());
        return editBlocks(worldId, layerName, name, create, blocks, removed, keepInfo, epoch);
    }

    /**
     * Draft changes of the blocks of a model or of a draft. The prefab of the model
     * is not changed: a commit covers its blocks by own ones, removed ones by air.
     *
     * @param create true to start a new model, which the first commit creates
     * @param set    blocks at their world position
     * @param remove world positions, none of them is set
     * @param epoch  epoch in which the draft is shown, null for the first one of the layer
     */
    @Transactional
    public EditResult editBlocks(
            String worldId,
            String layerName,
            String name,
            boolean create,
            Map<Vector3Int, LayerBlock> set,
            Set<Vector3Int> remove,
            Integer epoch) {
        return editBlocks(worldId, layerName, name, create, set, remove, Set.of(), epoch);
    }

    /**
     * @param keepInfo positions at which the metadata of the replaced block is taken over
     */
    private EditResult editBlocks(
            String worldId,
            String layerName,
            String name,
            boolean create,
            Map<Vector3Int, LayerBlock> set,
            Set<Vector3Int> remove,
            Set<Vector3Int> keepInfo,
            Integer epoch) {
        if (set.isEmpty() && (create || remove.isEmpty())) {
            throw new IllegalArgumentException(
                    create ? "A model needs at least one block" : "Nothing to change, pass blocks to set or to remove");
        }
        WLayer layer = requireModelLayer(worldId, layerName);
        requireEpoch(layer, epoch);
        int draftEpoch = epochOf(layer, epoch);
        if (create) {
            requireNewName(layer, draftEpoch, name);
        }
        BlockTypeCheck.require(
                blockTypeService,
                worldId,
                set.values().stream()
                        .map(block -> block.getBlock().getBlockTypeId())
                        .collect(Collectors.toSet()));

        Map<Vector3Int, LayerBlock> draft = draftService.findBlocks(layer, draftEpoch, name);
        WLayerModel model =
                create || !draft.isEmpty() ? findModel(layer, name).orElse(null) : requireModel(layer, name);
        Map<Vector3Int, LayerBlock> visible = visibleBlocks(model, draft);
        int infoKept = 0;
        for (Vector3Int position : keepInfo) {
            if (takeOverInfo(visible.get(position), set.get(position))) {
                infoKept++;
            }
        }
        Map<Vector3Int, LayerBlock> changes = new LinkedHashMap<>(set);
        int removed = 0;
        for (Vector3Int position : remove) {
            LayerBlock current = visible.get(position);
            if (current != null && !isAir(current)) {
                changes.put(position, air(position));
                removed++;
            }
        }
        draftService.write(layer, draftEpoch, name, changes.values());
        visible.putAll(changes);
        draft.putAll(changes);
        ModelState state = model == null
                ? draftState(layer, name, visible.values(), draft.size())
                : toState(layer, model, visible.values(), 0, draft.size());
        return new EditResult(state, set.size(), removed, remove.size() - removed, infoKept);
    }

    /** World positions at which a model or its draft shows a block, empty if there is no such model. */
    public Set<Vector3Int> findPositions(String worldId, String layerName, String name, Integer epoch) {
        WLayer layer = requireModelLayer(worldId, layerName);
        return visibleBlocks(
                        findModel(layer, name).orElse(null),
                        draftService.findBlocks(layer, epochOf(layer, epoch), name))
                .values()
                .stream()
                .filter(block -> !isAir(block))
                .map(block -> block.getBlock().getPosition())
                .collect(Collectors.toSet());
    }

    private Map<Vector3Int, LayerBlock> visibleBlocks(WLayerModel model, Map<Vector3Int, LayerBlock> draft) {
        Map<Vector3Int, LayerBlock> visible = new HashMap<>();
        if (model != null) {
            modelResolver
                    .resolveWorldBlocks(load(model))
                    .forEach(block -> visible.put(block.getBlock().getPosition(), block));
        }
        visible.putAll(draft);
        return visible;
    }

    private void requireNewName(WLayer layer, int epoch, String name) {
        if (StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("name is required");
        }
        requireUnusedName(
                name,
                usedNames(layer, draftService.findBlocksByModel(layer, epoch).keySet()));
    }

    private static LayerBlock toLayerBlock(BlockPlacement placement) {
        return LayerBlock.builder()
                .block(toBlock(placement))
                .group(StringUtils.trimToNull(placement.group()))
                .build();
    }

    /**
     * A replaced block keeps its function, e.g. a portal its target.
     *
     * @param replaced null if there was no block
     * @return true if there was metadata to take over
     */
    static boolean takeOverInfo(LayerBlock replaced, LayerBlock block) {
        if (replaced == null || isAir(replaced) || replaced.getBlock().getMetadata() == null) {
            return false;
        }
        block.getBlock().setMetadata(replaced.getBlock().getMetadata());
        return true;
    }

    static LayerBlock air(Vector3Int position) {
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(position)
                        .blockTypeId(BlockUtil.AIR_BLOCK_TYPE)
                        .build())
                .build();
    }

    /** A commit or another change meanwhile would get lost, or the recorded state would not be the one before. */
    private <T> T locked(WLayer layer, Supplier<T> change) {
        return writeLock.call(layer.getWorldId(), layer.getLayerDataId(), change);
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
        int changedChunks = layerService.transferModelToTerrain(model.getId(), true);
        return toState(layer, model, modelResolver.resolveWorldBlocks(model), changedChunks, null);
    }

    /** State of a model that does not exist before the commit, so it has no position yet. */
    private ModelState draftState(WLayer layer, String name, Collection<LayerBlock> blocks, int pendingBlocks) {
        return new ModelState(
                name, null, null, null, null, null, boundsOf(blocks), 0, pendingBlocks, hiddenBlocks(layer, blocks));
    }

    private ModelState toState(
            WLayer layer, WLayerModel model, Collection<LayerBlock> blocks, int changedChunks, Integer pendingBlocks) {
        return new ModelState(
                model.getName(),
                model.getReferenceModelId(),
                model.getMountX(),
                model.getMountY(),
                model.getMountZ(),
                model.getRotation(),
                boundsOf(blocks),
                changedChunks,
                pendingBlocks,
                hiddenBlocks(layer, blocks));
    }

    private Map<String, Integer> hiddenBlocks(WLayer layer, Collection<LayerBlock> blocks) {
        Map<String, Integer> hidden = sitePlanner.findHiddenBlocks(layer, blocks);
        return hidden.isEmpty() ? null : hidden;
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

    static void requireEpoch(WLayer layer, Integer epoch) {
        if (epoch != null && (layer.getEpoches() == null || !layer.getEpoches().contains(epoch))) {
            throw new IllegalArgumentException("Layer " + layer.getName() + " is not visible in epoch " + epoch
                    + ", only in " + layer.getEpoches());
        }
    }

    /** The requested epoch, otherwise the first one in which the layer is visible. */
    static int epochOf(WLayer layer, Integer epoch) {
        if (epoch != null) {
            return epoch;
        }
        return layer.getEpoches() == null || layer.getEpoches().isEmpty() ? 0 : Collections.min(layer.getEpoches());
    }

    private static List<Integer> epochesOf(WLayer layer) {
        return layer.getEpoches() == null || layer.getEpoches().isEmpty() ? List.of(0) : layer.getEpoches();
    }

    private Optional<WLayerModel> findModel(WLayer layer, String name) {
        return layerService.findModelSummaryByLayerDataIdAndName(layer.getLayerDataId(), name);
    }

    private WLayerModel requireModel(WLayer layer, String name) {
        return findModel(layer, name)
                .orElseThrow(() ->
                        new IllegalArgumentException("Model not found in layer " + layer.getName() + ": " + name));
    }

    /** The blocks of a draft have a fixed place in the world, so the model must not change below them. */
    private WLayerModel requireCommittedModel(WLayer layer, String name) {
        requireNoDraft(layer, name);
        return requireModel(layer, name);
    }

    private void requireNoDraft(WLayer layer, String name) {
        for (int epoch : epochesOf(layer)) {
            if (!draftService.findBlocks(layer, epoch, name).isEmpty()) {
                throw new IllegalArgumentException("Model " + name + " has uncommitted blocks in epoch " + epoch
                        + ". Use draft_commit or draft_discard first");
            }
        }
    }

    static void requireDistinct(List<BlockPlacement> set, List<BlockPosition> remove) {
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

    private static String freeName(String base, Set<String> names) {
        String name = base;
        for (int number = 2; names.contains(name); number++) {
            name = base + "-" + number;
        }
        return name;
    }

    /** New models are drawn above the existing ones. */
    static int nextOrder(List<WLayerModel> models) {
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
                own ? model.getSizeZ() : null,
                isHiddenOnMap(model) ? true : null);
    }

    private static boolean isHiddenOnMap(WLayerModel model) {
        return model.getParameters() != null
                && HIDDEN.equals(model.getParameters().get(MAP_PARAMETER));
    }

    static Block toBlock(BlockPlacement placement) {
        boolean directed = placement.pitch() != null || placement.yaw() != null;
        return Block.builder()
                .position(toVector(placement.position()))
                .blockTypeId(placement.blockId())
                .offsets(placement.extent() == null ? null : placement.extent().toOffsets())
                .rotation(
                        directed
                                ? RotationXY.builder()
                                        .x(placement.pitch() == null ? 0 : placement.pitch())
                                        .y(placement.yaw() == null ? 0 : placement.yaw())
                                        .build()
                                : null)
                .build();
    }

    static Vector3Int toVector(BlockPosition position) {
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
