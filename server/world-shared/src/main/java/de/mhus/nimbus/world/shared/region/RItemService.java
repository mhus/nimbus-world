package de.mhus.nimbus.world.shared.region;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/**
 * Unique items: creates them from templates, keeps their condition and finds the data of any item a player has.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RItemService {

    /** Server property of a template, overrides what its type says */
    public static final String PROPERTY_UNIQUE = "unique";

    /** Five times 0.2 is not exactly 1 */
    private static final double CONDITION_TOLERANCE = 1e-6;

    private static final String PARAMETER_WEARING_SLOT = "wearingSlot";
    private static final Set<String> UNIQUE_TYPES = Set.of("weapon", "armor", "tool");

    private final RItemRepository repository;
    private final WItemService templateService;
    private final MongoTemplate mongoTemplate;

    /** Whether every piece of the template is an item of its own, otherwise it is stacked. */
    public static boolean isUnique(WItem template) {
        if (template == null) return false;
        String unique =
                template.getServer() == null ? null : template.getServer().get(PROPERTY_UNIQUE);
        if (StringUtils.isNotBlank(unique)) return Boolean.parseBoolean(unique.trim());
        if (template.getPublicData() == null) return false;
        Map<String, String> parameters = template.getPublicData().getParameters();
        return parameters != null && StringUtils.isNotBlank(parameters.get(PARAMETER_WEARING_SLOT))
                || UNIQUE_TYPES.contains(
                        StringUtils.defaultString(template.getPublicData().getType()));
    }

    /** The region whose players own the item, also for the collection of a region like "@region:ymir". */
    public static String regionOf(WorldId worldId) {
        return worldId.toRegionCollection().getWorldName();
    }

    /**
     * Create a new item from a template.
     *
     * @throws IllegalArgumentException if there is no such template
     */
    public RItem create(WorldId worldId, String templateId) {
        // always loaded, the public data gets the id of the new item
        WItem template = templateService
                .findByItemId(worldId, templateId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown item: " + templateId));
        String itemId = ItemIds.newInstanceId(templateId);
        if (template.getPublicData() != null) template.getPublicData().setName(itemId);
        Instant now = Instant.now();
        RItem item = repository.insert(RItem.builder()
                .regionId(regionOf(worldId))
                .itemId(itemId)
                .templateId(templateId)
                .publicData(template.getPublicData())
                .server(template.getServer())
                .itemTier(template.getItemTier())
                .rarityCategory(template.getRarityCategory())
                .basePrice(template.getBasePrice())
                .materialPrice(template.getMaterialPrice())
                .craftingCost(template.getCraftingCost())
                .usageBonus(template.getUsageBonus())
                .rarityBonus(template.getRarityBonus())
                .createdAt(now)
                .updatedAt(now)
                .build());
        log.debug("Created item {} in region {}", itemId, item.getRegionId());
        return item;
    }

    /**
     * Copy a unique item with its values and condition, e.g. for the copy of a chest.
     *
     * @return the id of the copy, a stack keeps its id
     */
    public String copy(WorldId worldId, String itemId) {
        if (!ItemIds.isInstance(itemId)) return itemId;
        RItem item = repository
                .findByRegionIdAndItemId(regionOf(worldId), itemId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown item: " + itemId));
        item.setId(null);
        item.setItemId(ItemIds.newInstanceId(item.getTemplateId()));
        if (item.getPublicData() != null) item.getPublicData().setName(item.getItemId());
        return repository.insert(item).getItemId();
    }

    /** The data of an item, no matter if it is a unique one or a stack. */
    public Optional<WItem> resolve(WorldId worldId, String itemId) {
        if (!ItemIds.isInstance(itemId)) return templateService.findByItemId(worldId, itemId);
        return repository.findByRegionIdAndItemId(regionOf(worldId), itemId).map(item -> toWItem(worldId, item));
    }

    public List<RItem> findAll(String regionId, Collection<String> itemIds) {
        return repository.findByRegionIdAndItemIdIn(
                regionId, itemIds.stream().filter(ItemIds::isInstance).toList());
    }

    /** @return the new condition, empty if there is no such unique item */
    public Optional<Double> wear(String regionId, String itemId, double delta) {
        if (delta <= 0 || !ItemIds.isInstance(itemId)) return Optional.empty();
        RItem item =
                modify(regionId, itemId, new Update().inc("condition", -delta).set("updatedAt", Instant.now()));
        if (item == null) return Optional.empty();
        if (item.getCondition() > RItem.CONDITION_BROKEN + CONDITION_TOLERANCE) return Optional.of(item.getCondition());
        mongoTemplate.updateFirst(
                byItemId(regionId, itemId)
                        .addCriteria(Criteria.where("condition").lte(RItem.CONDITION_BROKEN + CONDITION_TOLERANCE)),
                new Update().set("condition", RItem.CONDITION_BROKEN),
                RItem.class);
        return Optional.of(RItem.CONDITION_BROKEN);
    }

    /**
     * Repair an item up to the condition, a better one stays as it is.
     *
     * @return the new condition, empty if there is no such unique item
     */
    public Optional<Double> repair(String regionId, String itemId, double condition) {
        double target = Math.clamp(condition, RItem.CONDITION_BROKEN, RItem.CONDITION_NEW);
        RItem item =
                modify(regionId, itemId, new Update().max("condition", target).set("updatedAt", Instant.now()));
        return Optional.ofNullable(item).map(RItem::getCondition);
    }

    public void delete(String regionId, String itemId) {
        if (ItemIds.isInstance(itemId)) repository.deleteByRegionIdAndItemId(regionId, itemId);
    }

    private RItem modify(String regionId, String itemId, Update update) {
        return mongoTemplate.findAndModify(
                byItemId(regionId, itemId),
                update,
                FindAndModifyOptions.options().returnNew(true),
                RItem.class);
    }

    private static Query byItemId(String regionId, String itemId) {
        return new Query(Criteria.where("regionId").is(regionId).and("itemId").is(itemId));
    }

    private static WItem toWItem(WorldId worldId, RItem item) {
        if (item.getPublicData() != null) item.getPublicData().setCondition(item.getCondition());
        return WItem.builder()
                .worldId(worldId.toRegionCollection().getId())
                .name(item.getItemId())
                .templateId(item.getTemplateId())
                .condition(item.getCondition())
                .publicData(item.getPublicData())
                .server(item.getServer())
                .itemTier(item.getItemTier())
                .rarityCategory(item.getRarityCategory())
                .basePrice(item.getBasePrice())
                .materialPrice(item.getMaterialPrice())
                .craftingCost(item.getCraftingCost())
                .usageBonus(item.getUsageBonus())
                .rarityBonus(item.getRarityBonus())
                .createdAt(item.getCreatedAt())
                .updatedAt(item.getUpdatedAt())
                .build();
    }
}
