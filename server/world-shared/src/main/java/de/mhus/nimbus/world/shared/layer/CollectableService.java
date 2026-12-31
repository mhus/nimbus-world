package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.PhysicsModifier;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Makes existing blocks resources that players can collect, e.g. a mushroom or ore. While it is empty, a block has
 * another look, of its block type or its own. All changes are drafts.
 */
@Service
@RequiredArgsConstructor
public class CollectableService {

    private static final int MAX_SIZE = 256;
    private static final int MAX_BLOCKS = 1000;

    private final VisibleBlockService blockService;
    private final WBlockTypeService blockTypeService;
    private final WItemService itemService;
    private final GroundEditService groundService;
    private final EditDraftService draftService;

    /**
     * Blocks of some types in a GROUND layer.
     *
     * @param layer null for the ground
     */
    public record Area(String layer, int x, int z, int sizeX, int sizeZ, List<String> blocks) {}

    /**
     * @param block      block type to turn the blocks into, null to keep them
     * @param emptyBlock block type whose look they have while they are empty, air for invisible ones, null for the look
     *                   that is defined by their type
     */
    public record Options(CollectRule rule, String block, String emptyBlock) {}

    /** @param model null if it belongs to none */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CollectableBlock(BlockPosition position, String block, String layer, String model, int epoch) {}

    /** @param serverInfo the same for all blocks, empty if they can not be collected any more */
    public record CollectResult(int count, Map<String, String> serverInfo, List<CollectableBlock> blocks) {}

    /**
     * Draft to make the blocks at these positions collectable.
     *
     * @throws IllegalArgumentException if one of them is missing, does something else or would look the same while it
     *                                  is empty. Nothing is changed then
     */
    public CollectResult set(String worldId, List<BlockPosition> positions, Options options, Integer epoch) {
        return set(worldId, find(worldId, positions, epoch), options);
    }

    /** Like {@link #set(String, List, Options, Integer)} for all blocks of some types in an area. */
    public CollectResult set(String worldId, Area area, Options options, Integer epoch) {
        return set(worldId, find(worldId, area, epoch), options);
    }

    /** Draft to make blocks normal ones again. */
    public CollectResult remove(String worldId, List<BlockPosition> positions, Integer epoch) {
        return remove(find(worldId, positions, epoch));
    }

    /** Like {@link #remove(String, List, Integer)} for all blocks of some types in an area. */
    public CollectResult remove(String worldId, Area area, Integer epoch) {
        return remove(find(worldId, area, epoch).stream()
                .filter(place -> CollectRule.isCollectable(place.block().getBlock()))
                .toList());
    }

    private CollectResult set(String worldId, List<Place> places, Options options) {
        WorldId world = worldOf(worldId);
        itemService.requireExisting(world, CollectRule.itemsOf(options.rule().reward()));
        if (StringUtils.isNotBlank(options.block())) {
            BlockTypeCheck.require(blockTypeService, world.getId(), List.of(options.block()));
        }
        BlockModifier emptyLook =
                StringUtils.isBlank(options.emptyBlock()) ? null : emptyLookOf(world, options.emptyBlock());
        Map<String, Boolean> typesWithLook = new HashMap<>();
        List<Change> changes = new ArrayList<>();
        for (Place place : places) {
            Block source = place.block().getBlock();
            requireNoOtherAction(source);
            Block block = options.rule().applyTo(source);
            if (StringUtils.isNotBlank(options.block())) {
                block.setBlockTypeId(options.block());
                block.setModifiers(null);
            }
            String status = options.rule().status();
            if (emptyLook != null) {
                setModifier(block, status, emptyLook);
            } else if (options.rule().cooldown() > 0
                    && !hasModifier(block, status)
                    && !typesWithLook.computeIfAbsent(
                            block.getBlockTypeId(), type -> hasStatus(typeOf(world, type), status))) {
                throw new IllegalArgumentException("Block type " + block.getBlockTypeId()
                        + " defines no look for the status " + status
                        + ". Add it with block_type_save or pass emptyBlock");
            }
            changes.add(new Change(place, block));
        }
        return toResult(blockService.draft(changes), options.rule().toServerInfo());
    }

    private CollectResult remove(List<Place> places) {
        List<Change> changes = places.stream()
                .map(place -> {
                    Block source = place.block().getBlock();
                    if (!CollectRule.isCollectable(source)) {
                        throw new IllegalArgumentException("Block " + source.getBlockTypeId() + " at "
                                + TypeUtil.toStringWorldCoord(source.getPosition()) + " can not be collected");
                    }
                    String status = StringUtils.defaultIfBlank(
                            source.getMetadata().getServer().get(CollectRule.PARAM_STATUS), CollectRule.EMPTY_STATUS);
                    Block block = BlockServerInfoService.withServerInfo(source, Map.of(), false);
                    setModifier(block, status, null);
                    return new Change(place, block);
                })
                .toList();
        return toResult(blockService.draft(changes), Map.of());
    }

    private List<Place> find(String worldId, List<BlockPosition> positions, Integer epoch) {
        if (positions.isEmpty() || positions.size() > MAX_BLOCKS) {
            throw new IllegalArgumentException("Pass 1 to " + MAX_BLOCKS + " positions");
        }
        return positions.stream()
                .distinct()
                .map(position -> blockService.require(worldId, ModelEditService.toVector(position), epoch))
                .toList();
    }

    private List<Place> find(String worldId, Area area, Integer epoch) {
        if (area.sizeX() < 1 || area.sizeZ() < 1 || area.sizeX() > MAX_SIZE || area.sizeZ() > MAX_SIZE) {
            throw new IllegalArgumentException("The size of the area has to be 1 to " + MAX_SIZE);
        }
        if (area.blocks() == null || area.blocks().isEmpty()) {
            throw new IllegalArgumentException("Name the types of the blocks in the area");
        }
        WLayer layer = groundService.requireGroundLayer(worldId, area.layer(), epoch);
        int layerEpoch = ModelEditService.epochOf(layer, epoch);
        DraftedTerrain terrain = draftService.openTerrain(layer, layerEpoch);
        List<Place> places = chunksOf(terrain, area).stream()
                .flatMap(key -> terrain.load(key).stream())
                .filter(chunk -> chunk.getBlocks() != null)
                .flatMap(chunk -> chunk.getBlocks().stream())
                .filter(block -> area.blocks().contains(block.getBlock().getBlockTypeId())
                        && isInside(area, block.getBlock().getPosition()))
                .map(block -> new Place(layer, null, layerEpoch, false, block))
                .sorted(Comparator.comparing(place -> place.block().getBlock().getPosition(), byColumn()))
                .toList();
        if (places.isEmpty()) {
            throw new IllegalArgumentException("Layer " + layer.getName() + " has none of these blocks in the area: "
                    + String.join(", ", area.blocks()));
        }
        if (places.size() > MAX_BLOCKS) {
            throw new IllegalArgumentException("The area has " + places.size() + " of these blocks, at most "
                    + MAX_BLOCKS + " can be changed at once");
        }
        return places;
    }

    private static Set<String> chunksOf(DraftedTerrain terrain, Area area) {
        Set<String> keys = new TreeSet<>();
        for (int x = area.x(); x < area.x() + area.sizeX(); x++) {
            for (int z = area.z(); z < area.z() + area.sizeZ(); z++) {
                keys.add(terrain.getWorld().getChunkKey(x, z));
            }
        }
        return keys;
    }

    private static boolean isInside(Area area, Vector3Int position) {
        return position.getX() >= area.x()
                && position.getX() < area.x() + area.sizeX()
                && position.getZ() >= area.z()
                && position.getZ() < area.z() + area.sizeZ();
    }

    private static Comparator<Vector3Int> byColumn() {
        return Comparator.<Vector3Int>comparingInt(Vector3Int::getX)
                .thenComparingInt(Vector3Int::getZ)
                .thenComparingInt(Vector3Int::getY);
    }

    /** A door or a sign would lose what it does. */
    private static void requireNoOtherAction(Block block) {
        if (block.getMetadata() == null
                || block.getMetadata().getServer() == null
                || block.getMetadata().getServer().isEmpty()
                || CollectRule.isCollectable(block)) {
            return;
        }
        throw new IllegalArgumentException("Block " + block.getBlockTypeId() + " at "
                + TypeUtil.toStringWorldCoord(block.getPosition()) + " already does something: "
                + block.getMetadata().getServer());
    }

    private BlockModifier emptyLookOf(WorldId world, String blockType) {
        if (BlockUtil.isAirType(blockType)) {
            BlockModifier invisible = new BlockModifier();
            invisible.setVisibility(VisibilityModifier.builder()
                    .shape(Shape.INVISIBLE.getTsIndex())
                    .build());
            invisible.setPhysics(PhysicsModifier.builder().solid(false).build());
            return invisible;
        }
        BlockType type = typeOf(world, blockType);
        if (!hasStatus(type, BlockUtil.DEFAULT_STATUS)) {
            throw new IllegalArgumentException("Block type " + blockType + " has no look");
        }
        return ModifierCopy.lookOf(type.getModifiers().get(BlockUtil.DEFAULT_STATUS));
    }

    private static boolean hasStatus(BlockType type, String status) {
        return type.getModifiers() != null && type.getModifiers().get(status) != null;
    }

    private static boolean hasModifier(Block block, String status) {
        return block.getModifiers() != null && block.getModifiers().containsKey(status);
    }

    /** @param modifier null to remove it */
    private static void setModifier(Block block, String status, BlockModifier modifier) {
        Map<String, BlockModifier> modifiers =
                block.getModifiers() == null ? new HashMap<>() : new HashMap<>(block.getModifiers());
        if (modifier == null) {
            modifiers.remove(status);
        } else {
            modifiers.put(status, modifier);
        }
        block.setModifiers(modifiers.isEmpty() ? null : modifiers);
    }

    private BlockType typeOf(WorldId world, String blockType) {
        return blockTypeService
                .findByBlockId(world, blockType)
                .map(WBlockType::getPublicData)
                .orElseThrow(() -> new IllegalArgumentException("Unknown block type: " + blockType));
    }

    private static WorldId worldOf(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId();
    }

    private static CollectResult toResult(List<Place> places, Map<String, String> serverInfo) {
        return new CollectResult(
                places.size(),
                serverInfo,
                places.stream()
                        .map(place -> {
                            Vector3Int position = place.block().getBlock().getPosition();
                            return new CollectableBlock(
                                    new BlockPosition(position.getX(), position.getY(), position.getZ()),
                                    place.block().getBlock().getBlockTypeId(),
                                    place.layer().getName(),
                                    place.model(),
                                    place.epoch());
                        })
                        .toList());
    }
}
