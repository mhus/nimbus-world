package de.mhus.nimbus.world.generator.flat;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.flat.FlatEditService.Area;
import de.mhus.nimbus.world.generator.flat.FlatEditService.PlantResult;
import de.mhus.nimbus.world.generator.flat.water.FlatWater;
import de.mhus.nimbus.world.generator.flat.water.WaterOperation;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.generator.WFlatState;
import de.mhus.nimbus.world.shared.layer.DraftedTerrain;
import de.mhus.nimbus.world.shared.layer.EditDraftService;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Draws rivers, lakes and swamps into the ground of the world, across the borders of hexes. The result is a draft like
 * a path: editors see it, and a commit writes it.
 */
@Service
@RequiredArgsConstructor
public class GroundDrawService {

    private static final int MAX_SIZE = 640;
    private static final int MAX_IMAGE_SIZE = 1000;
    private static final int DEFAULT_SEA_LEVEL = 60;
    private static final String DEFAULT_SEA_BLOCK = "n:o";
    /** The outermost columns are only there to see the ground around. */
    private static final int MARGIN = 2;

    private final GroundEditService groundService;
    private final EditDraftService draftService;
    private final FlatManipulatorService manipulatorService;
    private final FlatEditService flatEditService;
    private final FlatExportService exportService;
    private final FlatProtectionService protectionService;
    private final FlatPlantService plantService;

    /**
     * @param operation  name of a {@link WaterOperation}
     * @param parameters of the operation
     * @param layer      GROUND layer, null for the one that forms the ground of the world
     * @param epoch      null for the first one of the layer
     * @param preview    only calculate the result, change nothing
     */
    public record DrawRequest(
            String operation, Map<String, String> parameters, String layer, Integer epoch, boolean preview) {}

    /**
     * @param parameters   as they were used, with the heights of the water and the seed
     * @param waterColumns new columns with water
     * @param replaced     surfaces that are below the water now, by block
     * @param drafted      blocks in the draft of the ground, includes removed ones
     * @param plants       layers with plants that follow the ground, their drafts have to be committed too
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DrawResult(
            boolean preview,
            String layer,
            int epoch,
            Map<String, String> parameters,
            int waterColumns,
            Map<String, Integer> replaced,
            int drafted,
            List<PlantResult> plants) {}

    public DrawResult draw(String worldId, DrawRequest request) {
        WLayer layer = groundService.requireGroundLayer(worldId, request.layer(), request.epoch());
        int epoch = groundService.epochOf(layer, request.epoch());
        WaterOperation operation = manipulatorService
                .findManipulator(request.operation())
                .filter(WaterOperation.class::isInstance)
                .map(WaterOperation.class::cast)
                .orElseThrow(() -> new IllegalArgumentException("Unknown operation: " + request.operation()));
        operation.requireKnownParameters(request.parameters().keySet());
        Map<String, String> parameters = new TreeMap<>(request.parameters());
        parameters.computeIfAbsent(FlatParameter.SEED, name -> String.valueOf(new Random().nextInt(1_000_000)));

        DraftedTerrain terrain = draftService.openTerrain(layer, epoch);
        WWorld world = terrain.getWorld();
        GroundSurface before = new GroundSurface(world, terrain::load, Map.of());
        WFlat flat = readGround(world, layer, epoch, before, operation.findArea(parameters));
        WFlatState state = flat.state();
        FlatWater waterBefore = new FlatWater(flat);
        parameters = new TreeMap<>(operation.complete(flat, parameters));
        manipulatorService.executeManipulator(
                operation.getName(), flat, 0, 0, flat.getSizeX(), flat.getSizeZ(), parameters);
        flatEditService.requireKnownBlocks(flat, state);
        flat.removeBuriedExtraBlocks();

        FlatExportService.Calculation ground = exportService.calculate(
                flat, world, terrain::load, true, new GroundReader(flat, before).findUnchanged());
        List<LayerBlock> changes = terrain.findChanges(ground.chunks());
        List<PlantDraft> plants = followGround(
                world, layer, epoch, before, new GroundSurface(world, terrain::load, ground.chunks()), ground);
        if (!request.preview()) {
            draftService.write(layer, epoch, null, changes);
            plants.forEach(plant -> draftService.write(plant.layer(), epoch, null, plant.blocks()));
        }
        Map<String, Integer> replaced = countReplaced(flat, state, waterBefore);
        return new DrawResult(
                request.preview(),
                layer.getName(),
                epoch,
                parameters,
                replaced.values().stream().mapToInt(Integer::intValue).sum(),
                replaced,
                changes.size(),
                plants.stream().map(PlantDraft::result).toList());
    }

    /** The ground from above with its uncommitted changes, north at the top. */
    public BufferedImage view(String worldId, String layerName, Integer epoch, Area area, boolean heights) {
        WLayer layer = groundService.requireGroundLayer(worldId, layerName, epoch);
        int viewEpoch = groundService.epochOf(layer, epoch);
        DraftedTerrain terrain = draftService.openTerrain(layer, viewEpoch);
        WWorld world = terrain.getWorld();
        WFlat flat = readGround(world, layer, viewEpoch, new GroundSurface(world, terrain::load, Map.of()), area);
        FlatPreview.Section section = new FlatPreview.Section(MARGIN, MARGIN, area.sizeX(), area.sizeZ());
        int scale = Math.clamp(MAX_IMAGE_SIZE / Math.max(area.sizeX(), area.sizeZ()), 1, 8);
        return new FlatPreview(flat).draw(section, heights, scale);
    }

    /** A flat of the area that is not stored. The ground of buildings is locked. */
    private WFlat readGround(WWorld world, WLayer layer, int epoch, GroundSurface surface, Area area) {
        if (area.sizeX() < 1 || area.sizeZ() < 1 || area.sizeX() > MAX_SIZE || area.sizeZ() > MAX_SIZE) {
            throw new IllegalArgumentException("The area is " + area.sizeX() + " x " + area.sizeZ()
                    + " blocks, possible are 1 to " + MAX_SIZE
                    + ". Draw it in parts, e.g. a river from the last point of the part before with its height");
        }
        WFlat flat = WFlat.builder()
                .worldId(world.getWorldId())
                .layerDataId(layer.getLayerDataId())
                .flatId("draw")
                .mountX(area.x() - MARGIN)
                .mountZ(area.z() - MARGIN)
                .seaLevel(world.getSeaLevel() == null ? DEFAULT_SEA_LEVEL : world.getSeaLevel())
                .seaBlockId(world.getSeaBlockType() == null ? DEFAULT_SEA_BLOCK : world.getSeaBlockType())
                .epoch(epoch)
                .build();
        flat.initWithSize(area.sizeX() + 2 * MARGIN, area.sizeZ() + 2 * MARGIN);
        FlatMaterialService.palette(FlatMaterialService.PALETTE_MIMBUS).forEach(flat::setMaterial);
        GroundReader reader = new GroundReader(flat, surface);
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                reader.read(x, z);
            }
        }
        reader.finish();
        GroundReader lock = new GroundReader(flat, surface);
        protectionService.lockBuildings(flat, world, lock, surface);
        lock.finish();
        return flat;
    }

    private record PlantDraft(WLayer layer, List<LayerBlock> blocks, PlantResult result) {}

    private List<PlantDraft> followGround(
            WWorld world,
            WLayer ground,
            int epoch,
            GroundSurface before,
            GroundSurface after,
            FlatExportService.Calculation calculation) {
        List<PlantDraft> drafts = new ArrayList<>();
        for (WLayer layer : plantService.findLayers(ground, epoch)) {
            DraftedTerrain terrain = draftService.openTerrain(layer, epoch);
            FlatPlantService.PlantChange change = plantService.calculate(
                    world, terrain::load, before, after, calculation.chunks().keySet());
            List<LayerBlock> blocks = terrain.findChanges(change.chunks());
            if (!blocks.isEmpty()) {
                drafts.add(new PlantDraft(
                        layer,
                        blocks,
                        new PlantResult(layer.getName(), change.moved(), change.removed(), blocks.size())));
            }
        }
        return drafts;
    }

    private static Map<String, Integer> countReplaced(WFlat flat, WFlatState before, FlatWater waterBefore) {
        FlatWater water = new FlatWater(flat);
        Map<String, Integer> replaced = new LinkedHashMap<>();
        for (int z = 0; z < flat.getSizeZ(); z++) {
            for (int x = 0; x < flat.getSizeX(); x++) {
                if (water.surfaceAt(x, z) == FlatWater.NONE || waterBefore.surfaceAt(x, z) != FlatWater.NONE) {
                    continue;
                }
                WFlat.MaterialDefinition material =
                        before.materials().get(Byte.toUnsignedInt(before.columns()[x + z * flat.getSizeX()]));
                if (material != null) {
                    String block = BlockDef.of(material.getBlockDef())
                            .map(BlockDef::getBlockTypeId)
                            .orElse(material.getBlockDef());
                    replaced.merge(block, 1, Integer::sum);
                }
            }
        }
        return replaced;
    }
}
