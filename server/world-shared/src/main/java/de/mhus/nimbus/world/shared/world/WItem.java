package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.shared.annotations.GenerateTypeScript;
import de.mhus.nimbus.shared.annotations.TypeScript;
import de.mhus.nimbus.shared.types.Identifiable;
import java.time.Instant;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * MongoDB Entity for Items (inventory/template).
 * Items are reusable and can appear in different worlds without position.
 * For placed items with position, see WItemPosition.
 */
@Document(collection = "w_items")
@CompoundIndexes({@CompoundIndex(name = "world_name_idx", def = "{ 'worldId': 1, 'name': 1 }", unique = true)})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@GenerateTypeScript("entities")
public class WItem implements Identifiable {

    @Id
    @TypeScript(ignore = true)
    private String id;

    /**
     * World identifier where this item exists.
     */
    @Indexed
    private String worldId;

    /**
     * Unique technical name for this item (unique within world).
     */
    private String name;

    /**
     * Public data containing the Item DTO.
     * This includes itemType, name, description, modifier, and parameters.
     */
    @TypeScript(import_ = "Item", importPath = "../../types")
    private Item publicData;

    /**
     * Server-side parameters for gameplay configuration.
     * Not sent to clients.
     */
    @TypeScript(ignore = true)
    private Map<String, String> server;

    // --- Trading/Price fields (server-side only, not sent to clients) ---

    @TypeScript(ignore = true)
    private ItemTier itemTier;

    @TypeScript(ignore = true)
    private RarityCategory rarityCategory;

    @TypeScript(ignore = true)
    private Double basePrice;

    @TypeScript(ignore = true)
    private Double materialPrice;

    @TypeScript(ignore = true)
    private Double craftingCost;

    @TypeScript(ignore = true)
    private Double usageBonus;

    @TypeScript(ignore = true)
    private Double rarityBonus;

    private Instant createdAt;
    private Instant updatedAt;

    /**
     * Soft delete flag.
     */
    @Indexed
    @Builder.Default
    private boolean enabled = true;

    /** Template of a unique item, null for a template. Filled by RItemService, not stored here. */
    @Transient
    @TypeScript(ignore = true)
    private String templateId;

    /** Condition of a unique item (1.0 = new, 0.0 = broken), null for a template. Filled by RItemService. */
    @Transient
    @TypeScript(ignore = true)
    private Double condition;

    /**
     * Initialize timestamps for new item.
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

    /** The id recipes, quests and logic know the item by */
    public String templateName() {
        return templateId != null ? templateId : name;
    }

    /** Only a unique item can be broken, it has to be repaired before it can be used again */
    public boolean broken() {
        return condition != null && condition <= 0;
    }

    public WItem appendWorldPrefix() {
        if (publicData == null) return this;
        publicData.setName(WorldCollection.appendPrefix(worldId, publicData.getName()));
        return this;
    }

    public WItem removeWorldPrefix() {
        if (publicData == null) return this;
        publicData.setName(WorldCollection.removePrefix(publicData.getName()));
        return this;
    }
}
