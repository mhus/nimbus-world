package de.mhus.nimbus.world.shared.generator;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.shared.types.Identifiable;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.util.Strings;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * MongoDB Entity for flat terrain data used in world generation.
 * Stores height maps, column definitions, and extra blocks for world layers.
 */
@Document(collection = "w_flats")
@CompoundIndexes({
    @CompoundIndex(
            name = "worldId_layerDataId_flatId_idx",
            def = "{ 'worldId': 1, 'layerDataId': 1, 'flatId': 1 }",
            unique = true)
})
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WFlat implements Identifiable {

    public static final int MATERIAL_NOT_SET = 0;
    public static final int MATERIAL_NOT_SET_MUTABLE = 255;
    public static final int LEVEL_NOT_SET = 0;
    public static final int MATERIAL_OUT_OF_BOUND = -1;
    /** Ids below are used by the palettes. */
    private static final int FIRST_CUSTOM_MATERIAL = 100;

    private static final int MAX_SIZE = 650; // 600 + borders

    @Id
    @Getter
    private String id;

    @Indexed
    @Getter
    private String worldId;

    @Indexed
    @Getter
    private String layerDataId;

    @Getter
    private String flatId;

    @Getter
    @Setter
    private String title;

    @Getter
    @Setter
    private String description;

    @Getter
    private int mountX;

    @Getter
    private int mountZ;

    @Getter
    private int seaLevel;

    @Getter
    @Setter
    private String seaBlockId;
    /**
     * If true, unknown/not set columns are protected from modification
     * Set this after initial setting up block you want to modify. Leave others untouched at 0.
     */
    @Builder.Default
    @Getter
    @Setter
    private boolean unknownProtected = false;

    @Builder.Default
    @Getter
    @Setter
    private boolean borderProtected = true;

    @Getter
    private int sizeX;

    @Getter
    private int sizeZ;

    @Getter
    private byte[] levels;

    @Getter
    private byte[] columns;

    @Builder.Default
    private HashMap<String, String> extraBlocks = new HashMap<>(); // for water and ocean ...

    @Getter
    private HexVector2 hexGrid;

    /** Epoch the flat is made for, null for flats that do not belong to one. */
    @Getter
    private Integer epoch;

    /** When the flat and the layer were last the same: imported or exported. */
    @Getter
    @Setter
    private Instant syncedAt;

    /** True to replace paths and the ground of buildings by the flat, by default they are kept. */
    @Getter
    @Setter
    private boolean protectionDisabled;

    @Builder.Default
    private HashMap<Byte, MaterialDefinition> materials = new HashMap<>();

    // List of groupIds and their associated local block ids x/z (level) or x/y/z (extraBlocks)
    @Builder.Default
    @Getter
    private Map<String, Set<String>> groups = new HashMap<>();

    public void initWithSize(int sizeX, int sizeZ) {
        if (sizeX <= 0 || sizeZ <= 0 || sizeX > MAX_SIZE || sizeZ > MAX_SIZE)
            throw new IllegalArgumentException("Size out of range");
        if (this.sizeX != 0) throw new IllegalStateException("Already initialized");
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.levels = new byte[sizeX * sizeZ];
        this.columns = new byte[sizeX * sizeZ];
    }

    public boolean setLevel(int x, int z, int level) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) throw new IllegalArgumentException("Coordinates out of range");
        if (level < 0) level = 0;
        if (level > 255) level = 255;
        if (borderProtected) {
            if (x == 0 || z == 0 || x == sizeX - 1 || z == sizeZ - 1) return false;
        }
        if (unknownProtected && !isColumnSet(x, z)) {
            return false;
        }
        levels[x + z * sizeX] = (byte) level;
        return true;
    }

    public int getLevel(int x, int z) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) throw new IllegalArgumentException("Coordinates out of range");
        return Byte.toUnsignedInt(levels[x + z * sizeX]);
    }

    public int getLevelRobust(int x, int z) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) return -1;
        return Byte.toUnsignedInt(levels[x + z * sizeX]);
    }

    public boolean setColumn(int x, int z, int definition) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) throw new IllegalArgumentException("Coordinates out of range");
        if (definition < 0 || definition > 255) throw new IllegalArgumentException("Size out of range");
        if (borderProtected) {
            if (x == 0 || z == 0 || x == sizeX - 1 || z == sizeZ - 1) return false;
        }
        if (unknownProtected && !isColumnSet(x, z)) {
            return false;
        }
        columns[x + z * sizeX] = (byte) definition;
        return true;
    }

    public int getColumn(int x, int z) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) throw new IllegalArgumentException("Coordinates out of range");
        return Byte.toUnsignedInt(columns[x + z * sizeX]);
    }

    public int getColumnRobust(int x, int z) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) return MATERIAL_OUT_OF_BOUND;
        return Byte.toUnsignedInt(columns[x + z * sizeX]);
    }

    public boolean isColumnSet(int x, int z) {
        if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ) throw new IllegalArgumentException("Coordinates out of range");
        return columns[x + z * sizeX] == MATERIAL_NOT_SET ? false : true;
    }

    public MaterialDefinition getColumnMaterial(int x, int z) {
        int definition = getColumn(x, z);
        return getMaterial(definition);
    }

    public void setExtraBlock(int x, int y, int z, String blockId) {
        String name = x + "/" + z + "/" + y; // use local coordinates format
        if (blockId == null) extraBlocks.remove(name);
        else extraBlocks.put(name, blockId);
    }

    /** Remove the extra blocks of an area, e.g. the water of a lake that is replaced. */
    public void clearExtraBlocks(int x, int z, int sizeX, int sizeZ) {
        extraBlocks.keySet().removeIf(key -> {
            String[] position = key.split("/");
            int blockX = Integer.parseInt(position[0]);
            int blockZ = Integer.parseInt(position[1]);
            return blockX >= x && blockX < x + sizeX && blockZ >= z && blockZ < z + sizeZ;
        });
    }

    /** Remove extra blocks that are not above the ground any more, e.g. the water of a lake that was filled. */
    public void removeBuriedExtraBlocks() {
        extraBlocks.keySet().removeIf(key -> {
            String[] position = key.split("/");
            return getLevel(Integer.parseInt(position[0]), Integer.parseInt(position[1]))
                    >= Integer.parseInt(position[2]);
        });
    }

    public String getExtraBlock(int x, int y, int z) {
        String name = x + "/" + z + "/" + y; // use local coordinates format
        return extraBlocks.get(name);
    }

    public String[] getExtraBlocksForColumn(int x, int z) {
        String prefix = x + "/" + z + "/"; // use local coordinates format
        String[] res = new String[256];
        for (String key : extraBlocks.keySet()) {
            if (key.startsWith(prefix)) {
                String yStr = key.substring(prefix.length());
                int y = Integer.parseInt(yStr);
                if (y >= 0 && y < 256) res[y] = extraBlocks.get(key);
            }
        }
        return res;
    }

    public void setMaterial(int id, MaterialDefinition definition) {
        if (id < 1 || id > 254) // 0 = UNKNOWN_PROTECTED, 255 = UNKNOWN_NOT_PROTECTED
        throw new IllegalArgumentException("Definition id out of range");
        if (id == MATERIAL_NOT_SET) return;
        materials.put((byte) id, definition);
    }

    public MaterialDefinition getMaterial(int id) {
        if (id < 0 || id > 255) throw new IllegalArgumentException("Definition id out of range");
        if (id == MATERIAL_NOT_SET) return null;
        return materials.get((byte) id);
    }

    /**
     * Find the material for a block, or add one for it.
     *
     * @param material material id or block, e.g. "3" or "n:s"
     */
    public int resolveMaterial(String material) {
        if (StringUtils.isNumeric(material)) {
            int id = Integer.parseInt(material);
            if (id < 1 || id > 254 || getMaterial(id) == null) {
                throw new IllegalArgumentException("Unknown material: " + material);
            }
            return id;
        }
        return resolveBlock(material);
    }

    /** Material for a block with an optional status, a new one is added if there is none yet. */
    public int resolveBlock(String blockDef) {
        String block =
                blockAndStatus(blockDef).orElseThrow(() -> new IllegalArgumentException("Invalid block: " + blockDef));
        for (int id = 1; id < MATERIAL_NOT_SET_MUTABLE; id++) {
            MaterialDefinition definition = getMaterial(id);
            if (definition != null
                    && definition.getNextBlockDef() == null
                    && blockAndStatus(definition.getBlockDef())
                            .filter(block::equals)
                            .isPresent()) {
                return id;
            }
        }
        for (int id = FIRST_CUSTOM_MATERIAL; id < MATERIAL_NOT_SET_MUTABLE; id++) {
            if (getMaterial(id) == null) {
                setMaterial(
                        id,
                        MaterialDefinition.builder()
                                .blockDef(blockDef)
                                .hasOcean(true)
                                .build());
                return id;
            }
        }
        throw new IllegalArgumentException("The flat has too many materials");
    }

    private static Optional<String> blockAndStatus(String blockDef) {
        return BlockDef.of(blockDef)
                .map(def -> def.getBlockTypeId()
                        + (BlockUtil.isStatusDefault(def.getState()) ? "" : "@s:" + def.getState()));
    }

    /** Copy of everything that is changed while shaping the flat. */
    public WFlatState state() {
        Map<Integer, MaterialDefinition> definitions = new HashMap<>();
        materials.forEach((id, definition) -> definitions.put(Byte.toUnsignedInt(id), definition));
        Map<String, Set<String>> groupCopy = new HashMap<>();
        groups.forEach((group, positions) -> groupCopy.put(group, new HashSet<>(positions)));
        return new WFlatState(
                levels.clone(),
                columns.clone(),
                new HashMap<>(extraBlocks),
                definitions,
                groupCopy,
                protectionDisabled);
    }

    /** Go back to a state of this flat. */
    public void restore(WFlatState state) {
        setLevels(state.levels());
        setColumns(state.columns());
        extraBlocks = new HashMap<>(state.extraBlocks());
        materials = new HashMap<>();
        state.materials().forEach((id, definition) -> materials.put(id.byteValue(), definition));
        groups = new HashMap<>();
        state.groups().forEach((group, positions) -> groups.put(group, new HashSet<>(positions)));
        protectionDisabled = state.protectionDisabled();
    }

    public HashMap<Byte, MaterialDefinition> getMaterials() {
        return materials;
    }

    public void setMaterials(HashMap<Byte, MaterialDefinition> materials) {
        this.materials = materials != null ? materials : new HashMap<>();
    }

    public void setLevels(byte[] levels) {
        if (levels == null) throw new IllegalArgumentException("Levels cannot be null");
        if (levels.length != sizeX * sizeZ) throw new IllegalArgumentException("Levels array size mismatch");
        this.levels = levels.clone();
    }

    public void setColumns(byte[] columns) {
        if (columns == null) throw new IllegalArgumentException("Columns cannot be null");
        if (columns.length != sizeX * sizeZ) throw new IllegalArgumentException("Columns array size mismatch");
        this.columns = columns.clone();
    }

    @Getter
    private Instant createdAt;

    @Getter
    private Instant updatedAt;

    /**
     * Initialize timestamps for new flat.
     */
    public void touchCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    /**
     * Update modification timestamp.
     */
    public void touchUpdate() {
        updatedAt = Instant.now();
    }

    public Map<String, String> getExtraBlocks() {
        return extraBlocks;
    }

    @Data
    @Builder
    @NoArgsConstructor
    // Stays public: it has real callers (FlatController), and every initializer here equals the JVM
    // default, so there is nothing for Jackson's constructor creator to lose.
    @AllArgsConstructor
    public static class OffsetDefinition {
        private double one;
        private double two;
        private double oneEdge;
        private double twoEdge;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class MaterialDefinition {
        private String blockDef; // id + "@s:" + state e.g. n:s@s:100, n:s@s:101 - siehe BlockDef
        private String nextBlockDef; // id + "@" + state
        private boolean hasOcean;

        @Builder.Default
        private boolean isBlockMapDelta = true;

        @Builder.Default
        private Map<Integer, String> blockAtLevels = new HashMap<>(); // y -> block id

        @Builder.Default
        private OffsetDefinition higherOffsets =
                new OffsetDefinition(0.2, 0.8, 0.4, 1.0); // offset modifiers for higher neighbors

        @Builder.Default
        private OffsetDefinition lowerOffsets =
                new OffsetDefinition(-0.1, -0.2, -0.3, -0.4); // offset modifiers for lower neighbors

        /**
         * Returns the blockId for the y - starts at level
         * @param level - value from levels or ocean level
         * @param y - y coordinate
         * @return null or block id
         */
        public String getBlockAt(WFlat flat, int level, int y, String[] extraBlocks) {
            if (y < 0 || y > 255) return null;
            // first: my own block
            if (y == level) return blockDef;
            // second: extra block
            if (extraBlocks != null && extraBlocks[y] != null) return extraBlocks[y];
            // third: next block (fill below level - no ocean check here!)
            if (y < level) {
                if (isBlockMapDelta) {
                    String blockDefAtLevel = blockAtLevels.get(level - y);
                    if (blockDefAtLevel != null) return blockDefAtLevel;
                } else {
                    String blockDefAtLevel = blockAtLevels.get(level - y);
                    if (blockDefAtLevel != null) return blockDefAtLevel;
                }
                return nextBlockDef != null ? nextBlockDef : blockDef;
            }
            // finally: ocean block (only above terrain level!)
            if (hasOcean && y > level && y == flat.getSeaLevel()) return flat.getSeaBlockId();
            // or air
            return null;
        }

        /**
         * Returns the blockId for the y - starts at level
         * @param level - value from levels or ocean level
         * @param y - y coordinate
         * @return null or block id
         */
        public boolean isExtraBlock(WFlat flat, int level, int y, String[] extraBlocks) {
            if (y < 0 || y > 255) return false;
            // first: my own block
            if (y == level) return false;
            // second: extra block
            if (extraBlocks != null && extraBlocks[y] != null) return extraBlocks[y] != null;
            return false;
        }
    }

    public void setGroup(int x, int z, String groupId) {
        String localId = x + "/" + z;
        setGroup(localId, groupId);
    }

    public void setGroup(int x, int y, int z, String groupId) {
        String localId = x + "/" + y + "/" + z;
        setGroup(localId, groupId);
    }

    public String getGroup(int x, int z) {
        String localId = x + "/" + z;
        for (Map.Entry<String, Set<String>> entry : groups.entrySet()) {
            if (entry.getValue().contains(localId)) return entry.getKey();
        }
        return null;
    }

    public String getGroup(int x, int y, int z) {
        String localId = x + "/" + y + "/" + z;
        for (Map.Entry<String, Set<String>> entry : groups.entrySet()) {
            if (entry.getValue().contains(localId)) return entry.getKey();
        }
        return null;
    }

    public void removeGroup(String groupId) {
        setGroup(null, groupId);
    }

    private synchronized void setGroup(String localId, String groupId) {
        if (Strings.isBlank(groupId) && Strings.isBlank(localId)) {
            // nothing to do
            return;
        }
        if (Strings.isBlank(groupId)) {
            // remove from all groups
            for (Map.Entry<String, Set<String>> entry : groups.entrySet()) {
                entry.getValue().remove(localId);
            }
            return;
        }
        if (Strings.isBlank(localId)) {
            // remove all entries for this group
            groups.remove(groupId);
            return;
        }
        groups.computeIfAbsent(groupId, k -> new java.util.HashSet<>()).add(localId);
    }
}
