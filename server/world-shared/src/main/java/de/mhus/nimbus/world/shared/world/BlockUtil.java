package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.utils.TypeUtil;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import lombok.experimental.UtilityClass;

/**
 * Utility methods for Block operations.
 */
@UtilityClass
public class BlockUtil {

    public static final String AIR_BLOCK_TYPE = "n:0"; // Standard AIR block type identifier
    public static final String DEFAULT_STATUS = "default"; // Default block status
    public static final String OPEN_STATUS = "open"; // Status of an open door or window
    private static final String LEGACY_DEFAULT_STATUS = "0"; // Default status when it was still a number

    /**
     * Check if block type represents AIR (empty space).
     * AIR types: "0", "w/0", null, empty string
     *
     * @param blockTypeId Block type identifier
     * @return true if block type is AIR
     */
    public static boolean isAirType(String blockTypeId) {
        if (blockTypeId == null || blockTypeId.isEmpty()) {
            return true;
        }
        return "n:0".equals(blockTypeId)
                || "0".equals(blockTypeId)
                || "w:0".equals(blockTypeId)
                || "w/0".equals(blockTypeId);
    }

    /**
     * Extract position key from Block.
     *
     * @param block Block instance
     * @return Position key string
     */
    public static String positionKey(Block block) {
        return block != null ? TypeUtil.toStringWorldCoord(block.getPosition()) : "0,0,0";
    }

    /**
     * Extract collection from blockId.
     * Format: "{collection}:{key}" (e.g., "core:stone" → "core", "w:123" → "w")
     * If no collection prefix, defaults to "r".
     */
    public static String extractCollectionFromBlockId(String blockId) {
        if (blockId == null || !blockId.contains(":")) {
            return "r"; // default collection
        }
        String[] parts = blockId.split(":", 2);
        String group = parts[0].toLowerCase(Locale.ROOT);
        // Validate group format
        if (group.matches("^[a-z0-9_-]+$")) {
            return group;
        }
        return "r";
    }

    /**
     * Clone a block with all its properties.
     * Creates a deep copy of the block, excluding the position.
     * Position must be set separately after cloning.
     *
     * @param originalBlock Block to clone
     * @return Cloned block without position
     */
    public static Block cloneBlock(Block originalBlock) {
        if (originalBlock == null) {
            return null;
        }
        // TDOO also cloen modifiers ?
        return Block.builder()
                .blockTypeId(originalBlock.getBlockTypeId())
                .offsets(originalBlock.getOffsets())
                .rotation(originalBlock.getRotation())
                .faceVisibility(originalBlock.getFaceVisibility())
                .status(originalBlock.getStatus())
                .modifiers(originalBlock.getModifiers())
                .metadata(originalBlock.getMetadata())
                .level(originalBlock.getLevel())
                .source(originalBlock.getSource())
                .build();
    }

    public static String toChunkKey(WWorld world, Vector3 position) {
        int cx = world.getChunkX(position.getX());
        int cz = world.getChunkZ(position.getZ());
        return cx + ":" + cz;
    }

    public static String toChunkKey(Vector2Int position) {
        return position.getX() + ":" + position.getZ();
    }

    public static String toChunkKey(int chunkX, int xhunkZ) {
        return chunkX + ":" + xhunkZ;
    }

    public static Block createAirBlock(int x, int y, int z) {
        return Block.builder()
                .blockTypeId("0")
                .position(Vector3Int.builder().x(x).y(y).z(z).build())
                .build();
    }

    public static String positionKey(int worldX, int worldZ) {
        return worldX + "," + worldZ;
    }

    public static boolean isStatus(String status) {
        if (status == null) return false;
        return status.matches("^[a-z0-9_-]*$");
    }

    public static boolean isStatusDefault(String status) {
        return status == null
                || status.isEmpty()
                || DEFAULT_STATUS.equals(status)
                || LEGACY_DEFAULT_STATUS.equals(status);
    }

    /**
     * Name the default status and its modifier "default" in a block from the time when it was still "0".
     * An existing modifier for "default" wins.
     */
    public static void normalizeStatus(Block block) {
        if (LEGACY_DEFAULT_STATUS.equals(block.getStatus())) {
            block.setStatus(DEFAULT_STATUS);
        }
        Map<String, BlockModifier> modifiers = block.getModifiers();
        if (modifiers != null && modifiers.containsKey(LEGACY_DEFAULT_STATUS)) {
            Map<String, BlockModifier> normalized = new HashMap<>(modifiers);
            BlockModifier legacy = normalized.remove(LEGACY_DEFAULT_STATUS);
            normalized.putIfAbsent(DEFAULT_STATUS, legacy);
            block.setModifiers(normalized);
        }
    }
}
