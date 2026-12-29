package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Calculates which faces of the blocks in a chunk are visible.
 * Used when a chunk is rendered from its layers and when drafts are laid over a rendered chunk.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FaceVisibilityService {

    private static final int TOP = 1;
    private static final int BOTTOM = 2;
    private static final int LEFT = 4;
    private static final int RIGHT = 8;
    private static final int FRONT = 16;
    private static final int BACK = 32;
    private static final int FIXED = 64;

    private static final Set<BlockTypeType> COVERING_TYPES =
            Set.of(BlockTypeType.GROUND, BlockTypeType.PATH, BlockTypeType.BLOCK);

    private final WBlockTypeService blockTypeService;

    private record Position(int x, int y, int z) {
        static Position of(Block block) {
            return new Position(
                    block.getPosition().getX(),
                    block.getPosition().getY(),
                    block.getPosition().getZ());
        }
    }

    /**
     * Set the face visibility of all GROUND, PATH and BLOCK type blocks of a chunk.
     * A face is hidden only if another block of these types covers it. Faces at the chunk boundary stay
     * visible. Blocks of other types and blocks with the FIXED bit are not changed.
     *
     * @param blocks    all blocks of the chunk
     * @param cx        chunk X coordinate
     * @param cz        chunk Z coordinate
     * @param chunkSize chunk size
     * @param worldId   world to look up the block types
     */
    public void apply(Collection<Block> blocks, int cx, int cz, int chunkSize, String worldId) {
        WorldId wid = WorldId.of(worldId).orElse(null);
        if (wid == null) {
            log.warn("Invalid worldId for face visibility calculation: {}", worldId);
            return;
        }

        int minX = cx * chunkSize;
        int maxX = minX + chunkSize - 1;
        int minZ = cz * chunkSize;
        int maxZ = minZ + chunkSize - 1;

        Map<String, Boolean> coveringTypes = new HashMap<>();
        Map<Position, Block> covering = new HashMap<>();
        for (Block block : blocks) {
            if (block == null || block.getPosition() == null || block.getBlockTypeId() == null) {
                continue;
            }
            if (coveringTypes.computeIfAbsent(block.getBlockTypeId(), id -> isCovering(wid, id))) {
                covering.put(Position.of(block), block);
            }
        }

        Set<Position> positions = covering.keySet();
        for (Block block : covering.values()) {
            if (block.getFaceVisibility() != null && (block.getFaceVisibility() & FIXED) != 0) {
                continue;
            }
            int x = block.getPosition().getX();
            int y = block.getPosition().getY();
            int z = block.getPosition().getZ();

            int visible = 0;
            if (!positions.contains(new Position(x, y + 1, z))) visible |= TOP;
            if (!positions.contains(new Position(x, y - 1, z))) visible |= BOTTOM;
            if (x == minX || !positions.contains(new Position(x - 1, y, z))) visible |= LEFT;
            if (x == maxX || !positions.contains(new Position(x + 1, y, z))) visible |= RIGHT;
            if (z == maxZ || !positions.contains(new Position(x, y, z + 1))) visible |= FRONT;
            if (z == minZ || !positions.contains(new Position(x, y, z - 1))) visible |= BACK;
            block.setFaceVisibility(visible);
        }
        log.debug("Applied face visibility to chunk {}:{}, blocks: {}", cx, cz, covering.size());
    }

    private boolean isCovering(WorldId worldId, String blockTypeId) {
        return blockTypeService
                .findByBlockId(worldId, blockTypeId)
                .map(WBlockType::getPublicData)
                .map(data -> data.getType())
                .map(COVERING_TYPES::contains)
                .orElse(false);
    }
}
