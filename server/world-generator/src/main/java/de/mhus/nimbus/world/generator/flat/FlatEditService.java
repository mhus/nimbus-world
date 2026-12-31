package de.mhus.nimbus.world.generator.flat;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.flat.water.FlatWater;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.generator.WFlatService;
import de.mhus.nimbus.world.shared.generator.WFlatState;
import de.mhus.nimbus.world.shared.generator.WFlatStepService;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.TerrainCommitService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.redis.WaitingLock;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Shapes the ground of a hex in a flat. Nothing is visible in the world until the flat is exported, and it can
 * be changed and exported again as often as needed.
 */
@Service
@RequiredArgsConstructor
public class FlatEditService {

    private static final String FLAT_PREFIX = "edit_";
    private static final int MAX_PROFILE_COLUMNS = 200;
    private static final int MAX_IMAGE_SIZE = 1200;
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);
    private static final Duration MAX_LOCK_WAIT = Duration.ofMinutes(1);

    private final WFlatService flatService;
    private final WFlatStepService stepService;
    private final FlatCreateService createService;
    private final FlatExportService exportService;
    private final FlatManipulatorService manipulatorService;
    private final FlatProtectionService protectionService;
    private final FlatPlantService plantService;
    private final GroundEditService groundService;
    private final TerrainCommitService commitService;
    private final WLayerService layerService;
    private final WWorldService worldService;
    private final WBlockTypeService blockTypeService;
    private final WorldRedisLockService lockService;

    /** Rectangle in world coordinates. */
    public record Area(int x, int z, int sizeX, int sizeZ) {}

    /**
     * @param centerX  center of the hex
     * @param area     the flat, it is a bit larger than the hex
     * @param minLevel lowest surface of the shaped columns
     * @param unshaped columns of the hex that have no surface yet and are not exported
     * @param protection whether paths and the ground of buildings are kept
     * @param protectedColumns columns that are kept because of that
     * @param surface  number of columns by block
     * @param materials blocks by material id
     * @param steps    what can be undone, latest first
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FlatInfo(
            String flatId,
            int q,
            int r,
            Integer epoch,
            int centerX,
            int centerZ,
            Area area,
            int seaLevel,
            int minLevel,
            int maxLevel,
            int unshaped,
            boolean protection,
            int protectedColumns,
            Map<String, Integer> surface,
            Map<Integer, String> materials,
            List<String> steps) {}

    /**
     * @param area part of the flat, null for all of it
     * @param fade blocks over which the result runs out towards the border of the area, 0 for a sharp border
     */
    public record Operation(String name, Map<String, String> parameters, Area area, int fade) {}

    /** @param operations as they were run, with the seeds that were chosen */
    public record ApplyResult(List<Operation> operations, int changedColumns, FlatInfo flat) {}

    public record UndoResult(List<String> undone, FlatInfo flat) {}

    /**
     * @param preview    true if nothing was written
     * @param columns    columns that differ from the world, with those next to them
     * @param protectedColumns columns that are not exported, since they are paths or below buildings
     * @param userChanges commits of users in the same area. They are kept, or replaced if the protection is off
     * @param plants     layers in which plants follow the ground
     * @param blockers   why the export would be refused, only for the preview
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ExportResult(
            boolean preview,
            String layer,
            int columns,
            int blocks,
            int chunks,
            int unshaped,
            int protectedColumns,
            int userChanges,
            List<PlantResult> plants,
            List<String> blockers) {}

    /**
     * @param moved   plants that stand higher or lower now
     * @param removed plants that can not grow there any more, e.g. those of the sea on new land
     */
    public record PlantResult(String layer, int moved, int removed, int blocks) {}

    /**
     * @param block surface, null for columns that belong to the neighbors or are not shaped yet
     * @param water height of the water above it, null if it is dry
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProfileColumn(int x, int z, int level, String block, Integer water) {}

    /**
     * Rectangle of columns to set.
     *
     * @param level height of the surface, null to keep it
     * @param block surface, null to keep it
     */
    public record ColumnChange(Area area, Integer level, String block) {}

    /** @param lockedColumns columns that were left out: neighbors, paths and the ground of buildings */
    public record SetResult(int changedColumns, int lockedColumns, FlatInfo flat) {}

    /**
     * Continue with the flat of a hex, or create one with the ground of the hex.
     *
     * @param reload replace what is in the flat by the ground of the world, can be undone
     */
    public FlatInfo open(String worldId, String layerName, int epoch, int q, int r, boolean reload) {
        WWorld world = requireWorld(worldId);
        WLayer layer = groundService.requireGroundLayer(worldId, layerName, epoch);
        String flatId = FLAT_PREFIX + epoch + "_" + q + "_" + r + (layer.isBaseGround() ? "" : "_" + layer.getName());
        return lock(worldId, flatId, () -> {
            Optional<WFlat> existing =
                    flatService.findByWorldIdAndLayerDataIdAndFlatId(worldId, layer.getLayerDataId(), flatId);
            WFlat flat = existing.orElseGet(
                    () -> createService.createEditFlat(world, layer, flatId, TypeUtil.hexVector2(q, r), epoch));
            WFlatState before = flat.state();
            if (reload && existing.isPresent()) {
                GroundReader.readHex(flat, world, new GroundSurface(layerService, world, layer));
                stepService.record(flat, "reload", before);
            }
            readWorld(flat, world, layer);
            return toInfo(flatService.update(flat));
        });
    }

    /** Changes of a flat read all of it and write it back, so they have to run one after the other. */
    private <T> T lock(String worldId, String flatId, Supplier<T> action) {
        return new WaitingLock(
                        lockService,
                        LOCK_TTL,
                        MAX_LOCK_WAIT,
                        "The flat is being changed by someone else, try again later")
                .call("flat-edit:" + worldId + ":" + flatId, action);
    }

    /** Update what does not belong to the flat: the neighbors, paths and the ground of buildings. */
    private GroundSurface readWorld(WFlat flat, WWorld world, WLayer layer) {
        GroundSurface surface = new GroundSurface(layerService, world, layer);
        createService.refreshSurroundings(flat, surface);
        protectionService.protect(flat, world, surface);
        return surface;
    }

    /**
     * Keep paths and the ground of buildings, or give them back to the flat to replace them.
     *
     * @param enabled false to change these columns like all others
     */
    public FlatInfo setProtection(String worldId, String flatId, boolean enabled) {
        return lock(worldId, flatId, () -> switchProtection(worldId, flatId, enabled));
    }

    private FlatInfo switchProtection(String worldId, String flatId, boolean enabled) {
        WWorld world = requireWorld(worldId);
        WFlat flat = requireFlat(worldId, flatId);
        if (flat.isProtectionDisabled() != enabled) {
            return toInfo(flat);
        }
        WLayer layer = requireLayer(flat);
        WFlatState before = flat.state();
        flat.setProtectionDisabled(!enabled);
        if (enabled) {
            readWorld(flat, world, layer);
        } else {
            protectionService.release(flat, world, new GroundSurface(layerService, world, layer));
        }
        stepService.record(flat, enabled ? "protection on" : "protection off", before);
        flatService.update(flat);
        return toInfo(flat);
    }

    /** Run operations one after the other as one step. If one of them fails, nothing is changed. */
    public ApplyResult apply(String worldId, String flatId, List<Operation> operations) {
        return lock(worldId, flatId, () -> runAll(worldId, flatId, operations));
    }

    private ApplyResult runAll(String worldId, String flatId, List<Operation> operations) {
        if (operations == null || operations.isEmpty()) {
            throw new IllegalArgumentException("No operations");
        }
        WFlat flat = requireFlat(worldId, flatId);
        WFlatState before = flat.state();
        List<Operation> done = new ArrayList<>();
        for (Operation operation : operations) {
            done.add(run(flat, operation));
        }
        String title = done.stream().map(Operation::name).collect(Collectors.joining(", "));
        stepService.record(flat, title, before);
        flatService.update(flat);
        return new ApplyResult(done, countChanges(before, flat.state()), toInfo(flat));
    }

    /** Set the height or surface of single columns as one step. If one of the changes is invalid, nothing is changed. */
    public SetResult set(String worldId, String flatId, List<ColumnChange> changes) {
        return lock(worldId, flatId, () -> setAll(worldId, flatId, changes));
    }

    private SetResult setAll(String worldId, String flatId, List<ColumnChange> changes) {
        if (changes == null || changes.isEmpty()) {
            throw new IllegalArgumentException("No columns");
        }
        WFlat flat = requireFlat(worldId, flatId);
        WFlatState before = flat.state();
        int locked = 0;
        for (ColumnChange change : changes) {
            locked += set(flat, change);
        }
        requireKnownBlocks(flat, before);
        flat.removeBuriedExtraBlocks();
        stepService.record(flat, "set", before);
        flatService.update(flat);
        return new SetResult(countChanges(before, flat.state()), locked, toInfo(flat));
    }

    /** @return number of locked columns */
    private static int set(WFlat flat, ColumnChange change) {
        if (change.level() == null && change.block() == null) {
            throw new IllegalArgumentException("Level or block is needed");
        }
        if (change.level() != null && (change.level() < 1 || change.level() > 255)) {
            throw new IllegalArgumentException("Level has to be 1 to 255: " + change.level());
        }
        FlatPreview.Section section = toSection(flat, change.area());
        Integer material = change.block() == null ? null : flat.resolveMaterial(change.block());
        int locked = 0;
        for (int x = section.x(); x < section.x() + section.sizeX(); x++) {
            for (int z = section.z(); z < section.z() + section.sizeZ(); z++) {
                int column = flat.getColumn(x, z);
                if (column == WFlat.MATERIAL_NOT_SET) {
                    locked++;
                    continue;
                }
                if (column == WFlat.MATERIAL_NOT_SET_MUTABLE && (material == null || change.level() == null)) {
                    throw new IllegalArgumentException("Column " + (flat.getMountX() + x) + ";" + (flat.getMountZ() + z)
                            + " has no surface yet, it needs level and block");
                }
                if (change.level() != null) {
                    flat.setLevel(x, z, change.level());
                }
                if (material != null) {
                    flat.setColumn(x, z, material);
                }
            }
        }
        return locked;
    }

    /** Operations that can be used here, sorted by name. */
    public List<FlatManipulator> getOperations() {
        return manipulatorService.getManipulators().stream()
                .filter(FlatManipulator::isStepwise)
                .toList();
    }

    private Operation run(WFlat flat, Operation operation) {
        FlatManipulator manipulator = getOperations().stream()
                .filter(candidate -> candidate.getName().equals(operation.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown operation: " + operation.name()
                        + ". Available: "
                        + getOperations().stream().map(FlatManipulator::getName).collect(Collectors.joining(", "))));
        Map<String, String> parameters =
                new TreeMap<>(operation.parameters() == null ? Map.of() : operation.parameters());
        manipulator.requireKnownParameters(parameters.keySet());
        if (operation.area() != null && manipulator.isWholeHex()) {
            throw new IllegalArgumentException(operation.name() + " always works on the whole hex, omit the area");
        }
        if (operation.area() == null && operation.fade() > 0) {
            throw new IllegalArgumentException("fade needs an area, " + operation.name() + " has none");
        }
        if (manipulator.getParameters().stream().anyMatch(parameter -> FlatParameter.SEED.equals(parameter.name()))) {
            parameters.computeIfAbsent(FlatParameter.SEED, name -> String.valueOf(new Random().nextInt(1_000_000)));
        }
        parameters = new TreeMap<>(manipulator.complete(flat, parameters));
        FlatPreview.Section section = toSection(flat, operation.area());
        WFlatState before = flat.state();
        manipulatorService.executeManipulator(
                operation.name(), flat, section.x(), section.z(), section.sizeX(), section.sizeZ(), parameters);
        requireKnownBlocks(flat, before);
        if (operation.area() != null) {
            new AreaMask(section, operation.fade()).apply(flat, before);
        }
        flat.removeBuriedExtraBlocks();
        return new Operation(operation.name(), parameters, operation.area(), operation.fade());
    }

    /** Refuse materials that were added since and have an unknown block. */
    void requireKnownBlocks(WFlat flat, WFlatState before) {
        WorldId worldId = WorldId.of(flat.getWorldId()).orElseThrow();
        flat.getMaterials().forEach((id, material) -> {
            if (before.materials().containsKey(Byte.toUnsignedInt(id))) {
                return;
            }
            String block = BlockDef.of(material.getBlockDef()).orElseThrow().getBlockTypeId();
            if (blockTypeService.findByBlockId(worldId, block).isEmpty()) {
                throw new IllegalArgumentException("Unknown block type: " + block);
            }
        });
    }

    /** Take back the latest steps, exported ones only in the flat and not in the world. */
    public UndoResult undo(String worldId, String flatId, int steps) {
        return lock(worldId, flatId, () -> undoSteps(worldId, flatId, steps));
    }

    private UndoResult undoSteps(String worldId, String flatId, int steps) {
        WFlat flat = requireFlat(worldId, flatId);
        List<String> undone = new ArrayList<>();
        while (undone.size() < steps) {
            var step = stepService.undo(flat);
            if (step.isEmpty()) {
                break;
            }
            undone.add(step.get().title());
        }
        if (undone.isEmpty()) {
            throw new IllegalArgumentException("There is no step to undo in " + flatId);
        }
        // Paths and buildings may have changed after the step
        readWorld(flat, requireWorld(worldId), requireLayer(flat));
        flatService.update(flat);
        return new UndoResult(undone, toInfo(flat));
    }

    /** @param area part of the flat, null for all of it */
    public BufferedImage draw(String worldId, String flatId, Area area, boolean heights) {
        WFlat flat = requireFlat(worldId, flatId);
        FlatPreview.Section section = toSection(flat, area);
        int scale = Math.clamp(MAX_IMAGE_SIZE / Math.max(section.sizeX(), section.sizeZ()), 1, 8);
        return new FlatPreview(flat).draw(section, heights, scale);
    }

    /** Heights along a line in world coordinates. */
    public List<ProfileColumn> profile(String worldId, String flatId, int fromX, int fromZ, int toX, int toZ) {
        WFlat flat = requireFlat(worldId, flatId);
        int length = Math.max(Math.abs(toX - fromX), Math.abs(toZ - fromZ));
        int columns = Math.min(length + 1, MAX_PROFILE_COLUMNS);
        FlatWater water = new FlatWater(flat);
        List<ProfileColumn> profile = new ArrayList<>();
        for (int i = 0; i < columns; i++) {
            double share = columns == 1 ? 0 : i / (double) (columns - 1);
            int x = (int) Math.round(fromX + (toX - fromX) * share);
            int z = (int) Math.round(fromZ + (toZ - fromZ) * share);
            int level = flat.getLevelRobust(x - flat.getMountX(), z - flat.getMountZ());
            if (level >= 0) {
                int surface = water.surfaceAt(x - flat.getMountX(), z - flat.getMountZ());
                profile.add(new ProfileColumn(
                        x,
                        z,
                        level,
                        blockOf(flat, flat.getColumn(x - flat.getMountX(), z - flat.getMountZ())),
                        surface == FlatWater.NONE ? null : surface));
            }
        }
        return profile;
    }

    /**
     * Write the flat into its GROUND layer, players see it at once. Can be undone like other commits of the ground.
     *
     * @param preview       only calculate what would be changed
     * @param sharedEpoches write also if other epochs use the same layer, which are changed too
     */
    public ExportResult export(String worldId, String flatId, boolean preview, boolean sharedEpoches) {
        return lock(worldId, flatId, () -> write(worldId, flatId, preview, sharedEpoches));
    }

    private ExportResult write(String worldId, String flatId, boolean preview, boolean sharedEpoches) {
        WWorld world = requireWorld(worldId);
        WFlat flat = requireFlat(worldId, flatId);
        WLayer layer = requireLayer(flat);
        if (preview) {
            ExportPlan plan = calculateExport(flat, world, layer);
            TerrainCommitService.CommitPreview changes =
                    commitService.preview(layer, plan.ground().chunks());
            List<String> blockers = new ArrayList<>();
            findSharedEpoches(flat, layer, sharedEpoches).ifPresent(blockers::add);
            if (changes.conflict() != null) {
                blockers.add(changes.conflict());
            }
            List<PlantPreview> plants = previewPlants(flat, world, layer, plan, sharedEpoches);
            plants.forEach(plant -> blockers.addAll(plant.blockers()));
            return toResult(
                    flat,
                    world,
                    layer,
                    plan.ground().exportedColumns(),
                    changes.result(),
                    plants.stream().map(PlantPreview::result).toList(),
                    blockers);
        }
        findSharedEpoches(flat, layer, sharedEpoches).ifPresent(reason -> {
            throw new IllegalArgumentException(reason);
        });
        ExportPlan[] plan = new ExportPlan[1];
        Instant[] start = new Instant[1];
        TerrainCommitService.CommitResult written =
                commitService.commit(layer, FlatExportService.sourceOf(flat), () -> {
                    // Nobody can change the ground from here on until the export is written
                    start[0] = Instant.now();
                    plan[0] = calculateExport(flat, world, layer);
                    requirePlantsCanFollow(flat, world, layer, plan[0], sharedEpoches);
                    return plan[0].ground().chunks();
                });
        List<PlantResult> plants = movePlants(flat, world, layer, plan[0]);
        ExportResult result = toResult(flat, world, layer, plan[0].ground().exportedColumns(), written, plants, null);
        if (flat.isProtectionDisabled()) {
            // The changes before were replaced, so there is nothing left to protect
            flat.setSyncedAt(start[0]);
        }
        flatService.update(flat);
        return result;
    }

    /**
     * @param before ground as it is in the world
     * @param after  ground as it is after the export
     */
    private record ExportPlan(FlatExportService.Calculation ground, GroundSurface before, GroundSurface after) {}

    /** Only what differs from the world is written, so that untouched ground stays exactly as it is. */
    private ExportPlan calculateExport(WFlat flat, WWorld world, WLayer layer) {
        GroundSurface before = readWorld(flat, world, layer);
        FlatExportService.Calculation ground =
                exportService.calculate(flat, world, layer, true, new GroundReader(flat, before).findUnchanged());
        return new ExportPlan(ground, before, new GroundSurface(layerService, world, layer, ground.chunks()));
    }

    private record PlantPreview(PlantResult result, List<String> blockers) {}

    /** Layers in which nothing has to be changed are left out. */
    private List<PlantPreview> previewPlants(
            WFlat flat, WWorld world, WLayer ground, ExportPlan plan, boolean sharedEpoches) {
        List<PlantPreview> previews = new ArrayList<>();
        for (WLayer layer : plantService.findLayers(ground, flat.getEpoch())) {
            FlatPlantService.PlantChange change = calculatePlants(world, layer, plan);
            TerrainCommitService.CommitPreview changes = commitService.preview(layer, change.chunks());
            if (changes.result().blocks() == 0) {
                continue;
            }
            List<String> blockers = new ArrayList<>();
            findSharedEpoches(flat, layer, sharedEpoches).ifPresent(blockers::add);
            if (changes.conflict() != null) {
                blockers.add("Layer " + layer.getName() + ": " + changes.conflict());
            }
            previews.add(new PlantPreview(toPlantResult(layer, change, changes.result()), blockers));
        }
        return previews;
    }

    /** Checked before the ground is written, so that the plants do not stay behind. */
    private void requirePlantsCanFollow(
            WFlat flat, WWorld world, WLayer ground, ExportPlan plan, boolean sharedEpoches) {
        previewPlants(flat, world, ground, plan, sharedEpoches).stream()
                .flatMap(plant -> plant.blockers().stream())
                .findFirst()
                .ifPresent(reason -> {
                    throw new IllegalArgumentException(reason);
                });
    }

    private List<PlantResult> movePlants(WFlat flat, WWorld world, WLayer ground, ExportPlan plan) {
        List<PlantResult> results = new ArrayList<>();
        for (WLayer layer : plantService.findLayers(ground, flat.getEpoch())) {
            FlatPlantService.PlantChange[] change = new FlatPlantService.PlantChange[1];
            TerrainCommitService.CommitResult written =
                    commitService.commit(layer, FlatExportService.sourceOf(flat), () -> {
                        change[0] = calculatePlants(world, layer, plan);
                        return change[0].chunks();
                    });
            if (written.blocks() > 0) {
                results.add(toPlantResult(layer, change[0], written));
            }
        }
        return results;
    }

    private FlatPlantService.PlantChange calculatePlants(WWorld world, WLayer layer, ExportPlan plan) {
        return plantService.calculate(
                world,
                layer,
                plan.before(),
                plan.after(),
                plan.ground().chunks().keySet());
    }

    private static PlantResult toPlantResult(
            WLayer layer, FlatPlantService.PlantChange change, TerrainCommitService.CommitResult written) {
        return new PlantResult(layer.getName(), change.moved(), change.removed(), written.blocks());
    }

    /** @param blockers null if it was written */
    private ExportResult toResult(
            WFlat flat,
            WWorld world,
            WLayer layer,
            int columns,
            TerrainCommitService.CommitResult changes,
            List<PlantResult> plants,
            List<String> blockers) {
        return new ExportResult(
                blockers != null,
                layer.getName(),
                columns,
                changes.blocks(),
                changes.chunks(),
                toInfo(flat).unshaped(),
                protectionService.countProtected(flat, world),
                protectionService.findUserChanges(flat).commits(),
                plants,
                blockers);
    }

    private static Optional<String> findSharedEpoches(WFlat flat, WLayer layer, boolean allowed) {
        List<Integer> others = layer.getEpoches() == null
                ? List.of()
                : layer.getEpoches().stream()
                        .filter(epoch -> !epoch.equals(flat.getEpoch()))
                        .toList();
        return others.isEmpty() || allowed
                ? Optional.empty()
                : Optional.of("Layer " + layer.getName() + " also belongs to the epochs " + others
                        + ", they would be changed too. Use sharedEpoches if that is intended");
    }

    private WLayer requireLayer(WFlat flat) {
        return layerService
                .findByWorldIdAndLayerDataId(flat.getWorldId(), flat.getLayerDataId())
                .orElseThrow(() -> new IllegalArgumentException("The layer of the flat does not exist any more"));
    }

    private WWorld requireWorld(String worldId) {
        return worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
    }

    /** Flats of the world generator are not changed here, they are the state the world was created from. */
    private WFlat requireFlat(String worldId, String flatId) {
        WFlat flat = flatId.startsWith(FLAT_PREFIX) ? flatService.findByWorldAndFlatId(worldId, flatId) : null;
        if (flat == null) {
            throw new IllegalArgumentException("No flat to edit: " + flatId + ". Use flat_open to get one");
        }
        return flat;
    }

    private static FlatPreview.Section toSection(WFlat flat, Area area) {
        if (area == null) {
            return new FlatPreview.Section(0, 0, flat.getSizeX(), flat.getSizeZ());
        }
        int x = area.x() - flat.getMountX();
        int z = area.z() - flat.getMountZ();
        if (area.sizeX() < 1
                || area.sizeZ() < 1
                || x < 0
                || z < 0
                || x + area.sizeX() > flat.getSizeX()
                || z + area.sizeZ() > flat.getSizeZ()) {
            throw new IllegalArgumentException("The area has to be inside of the flat: x " + flat.getMountX() + " to "
                    + (flat.getMountX() + flat.getSizeX() - 1) + ", z " + flat.getMountZ() + " to "
                    + (flat.getMountZ() + flat.getSizeZ() - 1));
        }
        return new FlatPreview.Section(x, z, area.sizeX(), area.sizeZ());
    }

    private static int countChanges(WFlatState before, WFlatState after) {
        int changes = 0;
        for (int i = 0; i < before.levels().length; i++) {
            if (before.levels()[i] != after.levels()[i] || before.columns()[i] != after.columns()[i]) {
                changes++;
            }
        }
        return changes;
    }

    private static String blockOf(WFlat flat, int column) {
        WFlat.MaterialDefinition material = column == WFlat.MATERIAL_NOT_SET ? null : flat.getMaterial(column);
        return material == null ? null : material.getBlockDef();
    }

    private FlatInfo toInfo(WFlat flat) {
        int min = 255;
        int max = 0;
        int unshaped = 0;
        Map<String, Integer> surface = new TreeMap<>();
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                int column = flat.getColumn(x, z);
                if (column == WFlat.MATERIAL_NOT_SET) {
                    continue;
                }
                String block = blockOf(flat, column);
                if (block == null) {
                    unshaped++;
                    continue;
                }
                min = Math.min(min, flat.getLevel(x, z));
                max = Math.max(max, flat.getLevel(x, z));
                surface.merge(block, 1, Integer::sum);
            }
        }
        Map<Integer, String> materials = new TreeMap<>();
        flat.getMaterials().forEach((id, material) -> materials.put(Byte.toUnsignedInt(id), material.getBlockDef()));
        HexVector2 hex = flat.getHexGrid();
        WWorld world = requireWorld(flat.getWorldId());
        int[] center = HexMathUtil.hexToCartesian(hex, world.getPublicData().getHexGridSize());
        return new FlatInfo(
                flat.getFlatId(),
                hex.getQ(),
                hex.getR(),
                flat.getEpoch(),
                center[0],
                center[1],
                new Area(flat.getMountX(), flat.getMountZ(), flat.getSizeX(), flat.getSizeZ()),
                flat.getSeaLevel(),
                surface.isEmpty() ? 0 : min,
                max,
                unshaped,
                !flat.isProtectionDisabled(),
                protectionService.countProtected(flat, world),
                surface,
                materials,
                stepService.findSteps(flat).stream()
                        .map(WFlatStepService.Step::title)
                        .toList());
    }
}
