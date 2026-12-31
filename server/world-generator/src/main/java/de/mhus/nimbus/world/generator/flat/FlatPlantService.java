package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.flora.PlantGroup;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Lets the plants follow the ground they stand on. What else is in their layers is not touched. */
@Service
@RequiredArgsConstructor
public class FlatPlantService {

    /** No plant is wider than this, in blocks from its foot. */
    private static final int MAX_RADIUS = 16;

    private final WLayerService layerService;

    /**
     * @param chunks  new content by chunk key
     * @param moved   plants that stand higher or lower now
     * @param removed plants that can not grow there any more
     */
    public record PlantChange(Map<String, LayerChunkData> chunks, int moved, int removed) {}

    /** Layers with plants that stand on the ground of a layer. */
    public List<WLayer> findLayers(WLayer ground, int epoch) {
        if (!ground.isBaseGround()) {
            return List.of();
        }
        return layerService.findByWorldId(ground.getWorldId(), epoch).stream()
                .filter(layer -> layer.getLayerType() == LayerType.GROUND && !layer.isBaseGround())
                .toList();
    }

    /**
     * Calculate where the plants of a layer have to be, without writing anything.
     *
     * @param before       ground the plants stand on
     * @param after        ground they have to follow
     * @param groundChunks keys of the chunks in which the ground is changed
     */
    public PlantChange calculate(
            WWorld world, WLayer layer, GroundSurface before, GroundSurface after, Collection<String> groundChunks) {
        return calculate(
                world,
                key -> layerService.loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), key),
                before,
                after,
                groundChunks);
    }

    /** @param source content of the layer with the plants by chunk key. It is changed */
    public PlantChange calculate(
            WWorld world,
            Function<String, Optional<LayerChunkData>> source,
            GroundSurface before,
            GroundSurface after,
            Collection<String> groundChunks) {
        Map<String, LayerChunkData> chunks = loadChunks(world, source, groundChunks);
        Map<String, List<LayerBlock>> groups = new HashMap<>();
        for (LayerChunkData chunk : chunks.values()) {
            for (LayerBlock block : chunk.getBlocks()) {
                if (PlantGroup.isPlant(block.getGroup())
                        && block.getBlock() != null
                        && block.getBlock().getPosition() != null) {
                    groups.computeIfAbsent(block.getGroup(), group -> new ArrayList<>())
                            .add(block);
                }
            }
        }

        Map<LayerBlock, Integer> shifts = new IdentityHashMap<>();
        Set<LayerBlock> removed = Collections.newSetFromMap(new IdentityHashMap<>());
        int movedPlants = 0;
        int removedPlants = 0;
        for (List<LayerBlock> group : groups.values()) {
            for (PlantShape plant : PlantShape.split(group, before)) {
                GroundSurface.Footing old = before.findFooting(plant.footColumn());
                GroundSurface.Footing current = after.findFooting(plant.footColumn());
                if (old == null || current == null || old.equals(current)) {
                    continue;
                }
                boolean afloat = old.isAfloat(plant.footLevel());
                int shift = current.standingLevel(afloat) - old.standingLevel(afloat);
                if (!afloat && !fits(old, current, plant.topLevel(), shift)) {
                    removed.addAll(plant.blocks());
                    removedPlants++;
                    continue;
                }
                if (shift != 0) {
                    plant.blocks().forEach(block -> shifts.put(block, shift));
                    movedPlants++;
                }
            }
        }
        chunks.values().forEach(chunk -> move(chunk, shifts, removed));
        return new PlantChange(chunks, movedPlants, removedPlants);
    }

    /** Plants of the land do not grow under water and the other way round. What was below the water stays there. */
    private static boolean fits(GroundSurface.Footing old, GroundSurface.Footing current, int topLevel, int shift) {
        if (old.isFlooded() != current.isFlooded()) {
            return false;
        }
        return !old.isFlooded() || topLevel > old.water() || topLevel + shift <= current.water();
    }

    /** Plants that are not moved keep their place if a moved one meets them. */
    private static void move(LayerChunkData chunk, Map<LayerBlock, Integer> shifts, Set<LayerBlock> removed) {
        List<LayerBlock> blocks = new ArrayList<>();
        Set<Vector3Int> occupied = new HashSet<>();
        for (LayerBlock block : chunk.getBlocks()) {
            if (!shifts.containsKey(block) && !removed.contains(block)) {
                blocks.add(block);
                if (block.getBlock() != null) {
                    occupied.add(block.getBlock().getPosition());
                }
            }
        }
        for (LayerBlock block : chunk.getBlocks()) {
            Integer shift = shifts.get(block);
            if (shift == null) {
                continue;
            }
            Vector3Int position = block.getBlock().getPosition();
            Vector3Int target = Vector3Int.builder()
                    .x(position.getX())
                    .y(position.getY() + shift)
                    .z(position.getZ())
                    .build();
            if (occupied.add(target)) {
                block.getBlock().setPosition(target);
                blocks.add(block);
            }
        }
        chunk.setBlocks(blocks);
    }

    /** Also the chunks around, a plant may reach into them. */
    private Map<String, LayerChunkData> loadChunks(
            WWorld world, Function<String, Optional<LayerChunkData>> source, Collection<String> groundChunks) {
        int chunkSize = world.getPublicData().getChunkSize();
        int reach = Math.ceilDiv(MAX_RADIUS, chunkSize);
        Set<String> keys = new HashSet<>();
        for (String key : groundChunks) {
            String[] position = key.split(":");
            int cx = Integer.parseInt(position[0]);
            int cz = Integer.parseInt(position[1]);
            for (int x = cx - reach; x <= cx + reach; x++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    keys.add(TypeUtil.toStringChunkCoord(x, z));
                }
            }
        }
        Map<String, LayerChunkData> chunks = new HashMap<>();
        keys.forEach(key -> source.apply(key).ifPresent(chunk -> chunks.put(key, chunk)));
        return chunks;
    }
}
