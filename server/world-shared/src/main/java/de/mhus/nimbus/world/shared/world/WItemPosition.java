package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.Identifiable;
import de.mhus.nimbus.shared.utils.TypeUtil;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * MongoDB Entity for Item positions in the world.
 * Stores ItemBlockRef data for items placed in chunks.
 * Each item position is associated with a specific chunk for efficient spatial queries.
 * It is identified by its place: an item may lie at several places, but a place holds one item per epoch only.
 */
@Document(collection = "w_item_positions")
@CompoundIndexes({
    @CompoundIndex(name = "world_itemId_idx", def = "{ 'worldId': 1, 'itemId': 1 }"),
    @CompoundIndex(name = "world_epoches_idx", def = "{ 'worldId': 1, 'epoches': 1 }"),
    @CompoundIndex(
            name = "world_chunk_enabled_epoches_idx",
            def = "{ 'worldId': 1, 'chunk': 1, 'enabled': 1, 'epoches': 1 }")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WItemPosition implements Identifiable, CowEntity, EpochEntity {

    @Id
    private String id;

    /**
     * World identifier where this item exists.
     */
    @Indexed
    private String worldId;

    /**
     * Item identifier, the same item may lie at several places.
     */
    private String itemId;

    /**
     * Chunk key in format "cx:cz" (e.g., "0:0", "-1:2").
     * Indexed for efficient chunk-based queries.
     */
    @Indexed
    private String chunk;

    /**
     * Public data containing the ItemBlockRef DTO.
     * This is what gets serialized and sent to clients with chunk data.
     * A tombstone keeps the item it removes, its position tells the place.
     */
    private ItemBlockRef publicData;

    /**
     * Epoch assignment for this item position.
     * The item is visible in world instances with any of the listed epochs.
     * Empty list means not visible in any epoch.
     */
    @Builder.Default
    private List<Integer> epoches = new ArrayList<>();

    private Instant createdAt;
    private Instant updatedAt;

    /**
     * Gameplay visibility flag.
     */
    @Indexed
    @Builder.Default
    private boolean enabled = true;

    /**
     * COW tombstone flag. When true, marks this item position as deleted in this instance.
     */
    @Builder.Default
    private boolean tombstone = false;

    @Override
    @org.springframework.data.annotation.Transient
    public String getCowId() {
        if (publicData == null || publicData.getPosition() == null) {
            return itemId;
        }
        return TypeUtil.toStringWorldCoord(blockPosition());
    }

    /** Position of the block the item lies in. */
    public Vector3Int blockPosition() {
        return blockPosition(publicData.getPosition());
    }

    static Vector3Int blockPosition(Vector3 position) {
        return Vector3Int.builder()
                .x((int) Math.floor(position.getX()))
                .y((int) Math.floor(position.getY()))
                .z((int) Math.floor(position.getZ()))
                .build();
    }

    @Override
    @org.springframework.data.annotation.Transient
    public boolean isCowEnabled() {
        return enabled;
    }

    @Override
    @org.springframework.data.annotation.Transient
    public boolean isCowTombstone() {
        return tombstone;
    }

    /**
     * Initialize timestamps for new item position.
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
}
