package de.mhus.nimbus.world.shared.region;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.world.shared.world.ItemTier;
import de.mhus.nimbus.world.shared.world.RarityCategory;
import java.time.Instant;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A single, not stackable item with its own values and condition, e.g. one certain sword.
 * It is a copy of a template (WItem), later changes of the template do not affect it.
 * Where the item is (backpack, chest, ground) is stored there by its itemId.
 */
@Document(collection = "r_items")
@CompoundIndex(name = "region_itemId_idx", def = "{ 'regionId': 1, 'itemId': 1 }", unique = true)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RItem {

    public static final double CONDITION_NEW = 1.0;
    public static final double CONDITION_BROKEN = 0.0;

    @Id
    private String id;

    private String regionId;

    /** Unique in the region, see {@link ItemIds} */
    private String itemId;

    /** Name of the WItem this item was copied from */
    private String templateId;

    private Item publicData;

    /** Server-side parameters for gameplay, not sent to clients */
    private Map<String, String> server;

    private ItemTier itemTier;
    private RarityCategory rarityCategory;
    private Double basePrice;
    private Double materialPrice;
    private Double craftingCost;
    private Double usageBonus;
    private Double rarityBonus;

    /** 1.0 = new, 0.0 = broken */
    @Builder.Default
    private double condition = CONDITION_NEW;

    private Instant createdAt;
    private Instant updatedAt;
}
