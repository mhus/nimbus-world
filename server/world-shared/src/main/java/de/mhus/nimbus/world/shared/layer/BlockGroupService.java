package de.mhus.nimbus.world.shared.layer;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.ModelEditService.Bounds;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Handles blocks with the same group as one thing, e.g. a tree. Works on GROUND layers that lie on the ground, not on
 * the ground itself: it would have holes afterwards. All changes are drafts.
 */
@Service
@RequiredArgsConstructor
public class BlockGroupService {

    private static final int MAX_AREA = 128;

    private final WLayerService layerService;
    private final WWorldService worldService;
    private final EditDraftService draftService;
    private final GroundEditService groundService;
    private final WBlockTypeService blockTypeService;

    /** Rectangle in world coordinates. */
    public record Area(int x, int z, int sizeX, int sizeZ) {}

    /**
     * @param foot       one of the lowest blocks
     * @param blockTypes number of blocks by type
     */
    public record GroupInfo(
            String group, int blocks, BlockPosition foot, Bounds bounds, Map<String, Integer> blockTypes) {}

    /**
     * A group and a place where it is. Groups are searched from there, not in the whole world.
     *
     * @param x column in the chunk of one of its blocks
     */
    public record GroupRef(String group, int x, int z) {}

    /** @param dy null to keep the height above the ground */
    public record Offset(int dx, Integer dy, int dz) {}

    /**
     * @param epoch   epoch of the draft
     * @param groups  the groups as they are after the change, as they were for removed ones
     * @param covered blocks that were left out, because there is something else at their position
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GroupResult(boolean preview, String layer, int epoch, List<GroupInfo> groups, int covered) {}

    /**
     * @param blocks  number of written blocks
     * @param removed number of removed blocks
     */
    public record GroupCommit(String layer, int epoch, List<String> groups, int blocks, int removed) {}

    /** Groups with a block in the area, also those that are only drafted. */
    public List<GroupInfo> find(String worldId, String layerName, Integer epoch, Area area) {
        if (area.sizeX() < 1 || area.sizeZ() < 1 || area.sizeX() > MAX_AREA || area.sizeZ() > MAX_AREA) {
            throw new IllegalArgumentException("The size of the area has to be 1 to " + MAX_AREA);
        }
        Content content = open(worldId, layerName, epoch);
        Set<String> groups = new HashSet<>();
        List<GroupInfo> found = new ArrayList<>();
        for (int x = area.x(); x < area.x() + area.sizeX(); x++) {
            for (int z = area.z(); z < area.z() + area.sizeZ(); z++) {
                for (LayerBlock block : content.column(x, z)) {
                    if (StringUtils.isNotBlank(block.getGroup()) && groups.add(block.getGroup())) {
                        found.add(toInfo(block.getGroup(), content.findGroup(new GroupRef(block.getGroup(), x, z))));
                    }
                }
            }
        }
        return found;
    }

    /** Draft to move groups, each of them stays as it is. */
    public GroupResult move(
            String worldId,
            String layerName,
            Integer epoch,
            Collection<GroupRef> groups,
            Offset offset,
            boolean preview) {
        if (offset.dx() == 0 && offset.dz() == 0 && (offset.dy() == null || offset.dy() == 0)) {
            throw new IllegalArgumentException("Nothing to move, all offsets are 0");
        }
        Content content = open(worldId, layerName, epoch);
        List<List<LayerBlock>> moved = new ArrayList<>();
        for (GroupRef ref : requireDistinct(groups)) {
            List<LayerBlock> blocks = content.requireGroup(ref);
            int dy = offset.dy() == null ? content.climb(footOf(blocks), offset) : offset.dy();
            moved.add(blocks.stream()
                    .map(block -> copyTo(block, offset.dx(), dy, offset.dz()))
                    .toList());
            content.remove(blocks);
        }
        return write(content, moved, preview);
    }

    /** Draft to remove groups. */
    public GroupResult remove(
            String worldId, String layerName, Integer epoch, Collection<GroupRef> groups, boolean preview) {
        Content content = open(worldId, layerName, epoch);
        List<GroupInfo> removed = new ArrayList<>();
        for (GroupRef ref : requireDistinct(groups)) {
            List<LayerBlock> blocks = content.requireGroup(ref);
            removed.add(toInfo(ref.group(), blocks));
            content.remove(blocks);
        }
        content.draft(preview);
        return new GroupResult(preview, content.layer.getName(), content.epoch, removed, 0);
    }

    /**
     * Write the drafts of some groups into the layer, all other drafts stay as they are. Includes the places that the
     * groups have left.
     */
    public GroupCommit commit(String worldId, String layerName, Integer epoch, Collection<String> groups) {
        if (groups == null || groups.isEmpty()) {
            throw new IllegalArgumentException("No groups");
        }
        Content content = open(worldId, layerName, epoch);
        Map<Vector3Int, LayerBlock> drafts = content.draftsOf(Set.copyOf(groups));
        int removed =
                (int) drafts.values().stream().filter(BlockGroupService::isAir).count();
        draftService.commit(content.layer, content.epoch, null, drafts.keySet());
        return new GroupCommit(
                content.layer.getName(), content.epoch, List.copyOf(groups), drafts.size() - removed, removed);
    }

    /**
     * Draft to add new groups. Existing blocks are not replaced.
     *
     * @param groups blocks of each group
     */
    public GroupResult add(
            String worldId, String layerName, Integer epoch, List<List<LayerBlock>> groups, boolean preview) {
        BlockTypeCheck.require(
                blockTypeService,
                worldId,
                groups.stream()
                        .flatMap(List::stream)
                        .map(block -> block.getBlock().getBlockTypeId())
                        .distinct()
                        .toList());
        return write(open(worldId, layerName, epoch), groups, preview);
    }

    private GroupResult write(Content content, List<List<LayerBlock>> groups, boolean preview) {
        List<GroupInfo> written = new ArrayList<>();
        int covered = 0;
        for (List<LayerBlock> blocks : groups) {
            List<LayerBlock> free = content.add(blocks);
            covered += blocks.size() - free.size();
            if (free.isEmpty()) {
                BlockPosition foot = footOf(blocks);
                throw new IllegalArgumentException(
                        "There is something else at " + foot.x() + "," + foot.y() + "," + foot.z());
            }
            written.add(toInfo(free.getFirst().getGroup(), free));
        }
        content.draft(preview);
        return new GroupResult(preview, content.layer.getName(), content.epoch, written, covered);
    }

    private static Collection<GroupRef> requireDistinct(Collection<GroupRef> groups) {
        if (groups == null || groups.isEmpty()) {
            throw new IllegalArgumentException("No groups");
        }
        if (groups.stream().map(GroupRef::group).distinct().count() < groups.size()) {
            throw new IllegalArgumentException("A group is listed more than once");
        }
        return groups;
    }

    private Content open(String worldId, String layerName, Integer epoch) {
        if (StringUtils.isBlank(layerName)) {
            throw new IllegalArgumentException("The name of the layer is needed");
        }
        WLayer layer = groundService.requireGroundLayer(worldId, layerName, epoch);
        if (layer.isBaseGround()) {
            throw new IllegalArgumentException(
                    "Layer " + layerName + " is the ground itself. Use ground_edit_blocks or a flat to change it");
        }
        WWorld world = worldService
                .getByWorldId(layer.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        return new Content(world, layer, ModelEditService.epochOf(layer, epoch));
    }

    private static GroupInfo toInfo(String group, List<LayerBlock> blocks) {
        List<Vector3Int> positions =
                blocks.stream().map(BlockGroupService::positionOf).toList();
        return new GroupInfo(
                group,
                blocks.size(),
                footOf(blocks),
                new Bounds(
                        positions.stream().mapToInt(Vector3Int::getX).min().orElseThrow(),
                        positions.stream().mapToInt(Vector3Int::getY).min().orElseThrow(),
                        positions.stream().mapToInt(Vector3Int::getZ).min().orElseThrow(),
                        positions.stream().mapToInt(Vector3Int::getX).max().orElseThrow(),
                        positions.stream().mapToInt(Vector3Int::getY).max().orElseThrow(),
                        positions.stream().mapToInt(Vector3Int::getZ).max().orElseThrow()),
                blocks.stream()
                        .collect(Collectors.toMap(
                                block -> block.getBlock().getBlockTypeId(), block -> 1, Integer::sum, TreeMap::new)));
    }

    private static BlockPosition footOf(List<LayerBlock> blocks) {
        Vector3Int foot = blocks.stream()
                .map(BlockGroupService::positionOf)
                .min(Comparator.comparingInt(Vector3Int::getY)
                        .thenComparingInt(Vector3Int::getX)
                        .thenComparingInt(Vector3Int::getZ))
                .orElseThrow();
        return new BlockPosition(foot.getX(), foot.getY(), foot.getZ());
    }

    private static Vector3Int positionOf(LayerBlock block) {
        return block.getBlock().getPosition();
    }

    private static boolean isAir(LayerBlock block) {
        return StringUtils.isBlank(block.getBlock().getBlockTypeId())
                || BlockUtil.isAirType(block.getBlock().getBlockTypeId());
    }

    private static LayerBlock copyTo(LayerBlock source, int dx, int dy, int dz) {
        Block block = source.getBlock();
        Vector3Int position = block.getPosition();
        return LayerBlock.builder()
                .group(source.getGroup())
                .metadata(source.getMetadata())
                .block(Block.builder()
                        .position(Vector3Int.builder()
                                .x(position.getX() + dx)
                                .y(position.getY() + dy)
                                .z(position.getZ() + dz)
                                .build())
                        .blockTypeId(block.getBlockTypeId())
                        .offsets(block.getOffsets())
                        .rotation(block.getRotation())
                        .faceVisibility(block.getFaceVisibility())
                        .status(block.getStatus())
                        .modifiers(block.getModifiers())
                        .metadata(block.getMetadata())
                        .level(block.getLevel())
                        .build())
                .build();
    }

    /** Blocks of a layer with its drafts, chunks are loaded when they are needed. */
    private class Content {

        private final WWorld world;
        private final WLayer layer;
        private final int epoch;
        private final Map<String, Map<Vector3Int, LayerBlock>> drafts = new HashMap<>();
        private final Map<String, Map<Vector3Int, LayerBlock>> chunks = new HashMap<>();
        private final Map<Vector3Int, LayerBlock> stored = new HashMap<>();
        private final Map<Vector3Int, LayerBlock> changes = new LinkedHashMap<>();
        private final Set<Vector3Int> withdrawn = new HashSet<>();

        Content(WWorld world, WLayer layer, int epoch) {
            this.world = world;
            this.layer = layer;
            this.epoch = epoch;
            draftService
                    .findBlocks(layer, epoch, "")
                    .forEach((position, block) -> drafts.computeIfAbsent(keyOf(position), key -> new HashMap<>())
                            .put(position, block));
        }

        List<LayerBlock> column(int x, int z) {
            return chunk(world.getChunkKey(x, z)).values().stream()
                    .filter(block ->
                            positionOf(block).getX() == x && positionOf(block).getZ() == z)
                    .toList();
        }

        List<LayerBlock> requireGroup(GroupRef ref) {
            List<LayerBlock> blocks = findGroup(ref);
            if (blocks.isEmpty()) {
                throw new IllegalArgumentException("Group " + ref.group() + " is not in the chunk of " + ref.x() + ","
                        + ref.z() + " of layer " + layer.getName());
            }
            return blocks;
        }

        /** Follows the group from chunk to chunk. */
        List<LayerBlock> findGroup(GroupRef ref) {
            List<LayerBlock> blocks = new ArrayList<>();
            Set<String> visited = new HashSet<>();
            Deque<int[]> next = new ArrayDeque<>();
            next.add(new int[] {world.getChunkX(ref.x()), world.getChunkZ(ref.z())});
            while (!next.isEmpty()) {
                int[] position = next.poll();
                String key = TypeUtil.toStringChunkCoord(position[0], position[1]);
                if (!visited.add(key)) {
                    continue;
                }
                List<LayerBlock> found = chunk(key).values().stream()
                        .filter(block -> ref.group().equals(block.getGroup()))
                        .toList();
                if (found.isEmpty()) {
                    continue;
                }
                blocks.addAll(found);
                for (int x = -1; x <= 1; x++) {
                    for (int z = -1; z <= 1; z++) {
                        next.add(new int[] {position[0] + x, position[1] + z});
                    }
                }
            }
            return blocks;
        }

        /** Drafts that write a block of the groups or replace a stored one, which is air without a group. */
        Map<Vector3Int, LayerBlock> draftsOf(Set<String> groups) {
            Map<Vector3Int, LayerBlock> found = new HashMap<>();
            Set<String> written = new TreeSet<>();
            drafts.forEach((key, blocks) -> {
                chunk(key);
                blocks.forEach((position, block) -> {
                    Set<String> involved = Stream.of(block, stored.get(position))
                            .filter(Objects::nonNull)
                            .map(LayerBlock::getGroup)
                            .filter(StringUtils::isNotBlank)
                            .collect(Collectors.toSet());
                    if (!Collections.disjoint(involved, groups)) {
                        found.put(position, block);
                        written.addAll(involved);
                    }
                });
            });
            List<String> unchanged =
                    groups.stream().filter(group -> !written.contains(group)).toList();
            if (!unchanged.isEmpty()) {
                throw new IllegalArgumentException(
                        "No uncommitted blocks of " + unchanged + " in layer " + layer.getName());
            }
            written.removeAll(groups);
            if (!written.isEmpty()) {
                throw new IllegalArgumentException(
                        "Groups that take the place of each other have to be committed together, also needed: "
                                + written);
            }
            return found;
        }

        /** Difference of the ground between the old and the new place. */
        int climb(BlockPosition foot, Offset offset) {
            GroundHeights heights = new GroundHeights(
                    layerService, world, groundService.requireGroundLayer(layer.getWorldId(), null, epoch));
            return heights.find(foot.x() + offset.dx(), foot.z() + offset.dz()).groundLevel()
                    - heights.find(foot.x(), foot.z()).groundLevel();
        }

        void remove(List<LayerBlock> blocks) {
            for (LayerBlock block : blocks) {
                Vector3Int position = positionOf(block);
                chunk(keyOf(position)).remove(position);
                if (stored.containsKey(position)) {
                    changes.put(position, ModelEditService.air(position));
                } else {
                    // Only drafted. Air would hide the block of the layer below, e.g. the ground
                    changes.remove(position);
                    withdrawn.add(position);
                }
            }
        }

        /** @return blocks for which there was space */
        List<LayerBlock> add(List<LayerBlock> blocks) {
            List<LayerBlock> added = new ArrayList<>();
            for (LayerBlock block : blocks) {
                Vector3Int position = positionOf(block);
                if (chunk(keyOf(position)).putIfAbsent(position, block) == null) {
                    changes.put(position, block);
                    added.add(block);
                }
            }
            return added;
        }

        void draft(boolean preview) {
            if (preview) {
                return;
            }
            withdrawn.removeAll(changes.keySet());
            if (!withdrawn.isEmpty()) {
                draftService.withdraw(layer, epoch, null, withdrawn);
            }
            if (!changes.isEmpty()) {
                draftService.write(layer, epoch, null, changes.values());
            }
        }

        private Map<Vector3Int, LayerBlock> chunk(String key) {
            return chunks.computeIfAbsent(key, this::load);
        }

        private Map<Vector3Int, LayerBlock> load(String key) {
            Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
            layerService
                    .loadTerrainChunk(layer.getWorldId(), layer.getLayerDataId(), key)
                    .map(LayerChunkData::getBlocks)
                    .orElseGet(List::of)
                    .stream()
                    .filter(block -> block.getBlock() != null && positionOf(block) != null)
                    .forEach(block -> blocks.put(positionOf(block), block));
            blocks.values().removeIf(BlockGroupService::isAir);
            stored.putAll(blocks);
            blocks.putAll(drafts.getOrDefault(key, Map.of()));
            blocks.values().removeIf(BlockGroupService::isAir);
            return blocks;
        }

        private String keyOf(Vector3Int position) {
            return world.getChunkKey(position.getX(), position.getZ());
        }
    }
}
