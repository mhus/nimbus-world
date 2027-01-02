package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.shared.annotations.GenerateTypeScript;
import de.mhus.nimbus.shared.annotations.TypeScript;
import de.mhus.nimbus.shared.types.Identifiable;
import de.mhus.nimbus.world.shared.world.EpochEntity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * Layer entity - main registry for all layers.
 * References specific layer data (LayerTerrain or LayerModel).
 */
@Document(collection = "w_layers")
@CompoundIndexes({
    @CompoundIndex(name = "world_name_idx", def = "{ 'worldId': 1, 'name': 1 }", unique = true),
    @CompoundIndex(name = "world_order_idx", def = "{ 'worldId': 1, 'order': 1 }"),
    @CompoundIndex(name = "world_enabled_idx", def = "{ 'worldId': 1, 'enabled': 1 }"),
    @CompoundIndex(name = "world_epoches_idx", def = "{ 'worldId': 1, 'epoches': 1, 'enabled': 1 }"),
    @CompoundIndex(name = "world_layerDataId_idx", def = "{ 'worldId': 1, 'layerDataId': 1 }", unique = true)
})
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@GenerateTypeScript("entities")
public class WLayer implements Identifiable, EpochEntity {

    @Id
    @TypeScript(ignore = true)
    private String id;

    @Indexed
    private String worldId;

    private String name;

    @TypeScript(optional = true)
    private String title;

    /**
     * Name of the layer this one was detached from to go on separately in later epochs. Names are unique in a world,
     * this tells that e.g. "flora-1" is the "flora" of its epochs.
     */
    @TypeScript(optional = true)
    private String origin;

    @TypeScript(follow = true)
    private LayerType layerType;

    /**
     * Reference to LayerTerrain or LayerModel collection.
     */
    private String layerDataId;

    /**
     * If true, this layer affects all chunks in the world.
     * If false, only chunks in affectedChunks list are affected.
     */
    @Builder.Default
    private boolean allChunks = true;

    /**
     * List of chunk keys (format: "cx:cz") affected by this layer.
     * Only used if allChunks is false.
     */
    @Builder.Default
    private List<String> affectedChunks = new ArrayList<>();

    /**
     * Layer overlay order.
     * Lower values are rendered first (bottom), higher values on top.
     */
    @Builder.Default
    private int order = 100;

    /**
     * Layer enabled flag (soft delete).
     */
    @Builder.Default
    private boolean enabled = true;

    /**
     * Group mapping: group ID -> group title (optional).
     * Provides display titles for groups defined in the layer.
     * If a group has no title mapping, the frontend displays the group ID itself.
     * This is for Ground Layers, Model Layers use a mapping in WLayerModel.
     * Example: {"1": "Black River", "river-123": "Main River"}
     */
    @Builder.Default
    private Map<String, String> groups = new HashMap<>();

    /**
     * Base ground layer flag.
     * If true, this layer is the base ground layer for the world.
     */
    @Builder.Default
    private boolean baseGround = false;

    /**
     * Epoch assignment for this layer.
     * The layer and its data (terrain/model) are visible in all listed epochs.
     * Empty list means not visible in any epoch.
     */
    @Builder.Default
    private List<Integer> epoches = new ArrayList<>();

    private Instant createdAt;
    private Instant updatedAt;

    /**
     * Set creation and update timestamps.
     */
    public void touchCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    /**
     * Update the update timestamp.
     */
    public void touchUpdate() {
        updatedAt = Instant.now();
    }
}
