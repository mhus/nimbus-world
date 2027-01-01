package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.generated.scrawl.ScriptActionDefinition;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.shared.region.RItemService;
import de.mhus.nimbus.world.shared.world.ItemTier;
import de.mhus.nimbus.world.shared.world.RarityCategory;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.*;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class ItemTools implements McpToolBean {

    private static final Set<String> TARGETING_MODES = Set.of("ENTITY", "BLOCK", "BOTH", "GROUND", "ALL");

    /** The client does not look further */
    private static final double MAX_RANGE = 64;

    private final WItemService itemService;

    @Tool(
            name = "list_items",
            description = "List all items for a region. Returns itemId, itemType, title, and enabled status.")
    public Map<String, Object> listItems(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Optional search query to filter by title or itemType", required = false)
                    String query) {
        log.debug("MCP: List items: worldId={}, query={}", worldId, query);

        if (Strings.isBlank(worldId)) {
            throw new McpToolException("worldId is required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        List<WItem> entities;
        if (Strings.isBlank(query)) {
            entities = itemService.findEnabledByWorldId(wid);
        } else {
            entities = itemService.findEnabledByWorldIdAndQuery(wid, query);
        }

        var dtos = entities.stream()
                .map(e -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("name", e.getName());
                    if (e.getPublicData() != null) {
                        map.put(
                                "itemType",
                                e.getPublicData().getItemType() != null
                                        ? e.getPublicData().getItemType()
                                        : "");
                        map.put(
                                "type",
                                e.getPublicData().getType() != null
                                        ? e.getPublicData().getType()
                                        : "");
                        map.put(
                                "title",
                                e.getPublicData().getTitle() != null
                                        ? e.getPublicData().getTitle()
                                        : "");
                        map.put(
                                "texture",
                                e.getPublicData().getTexture() != null
                                        ? e.getPublicData().getTexture()
                                        : "");
                    }
                    map.put("enabled", e.isEnabled());
                    if (e.getItemTier() != null)
                        map.put("itemTier", e.getItemTier().name());
                    if (e.getRarityCategory() != null)
                        map.put("rarityCategory", e.getRarityCategory().name());
                    if (e.getBasePrice() != null) map.put("basePrice", e.getBasePrice());
                    return map;
                })
                .toList();

        return Map.of(
                "worldId", worldId,
                "count", dtos.size(),
                "items", dtos);
    }

    @Tool(
            name = "get_item",
            description = "Get a single item by its itemId. Returns full public data including modifier.")
    public Map<String, Object> getItem(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Item ID (e.g. UUID or custom ID)") String itemId) {
        log.debug("MCP: Get item: worldId={}, itemId={}", worldId, itemId);

        if (Strings.isBlank(worldId) || Strings.isBlank(itemId)) {
            throw new McpToolException("worldId and itemId are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        WItem entity = itemService
                .findByItemId(wid, itemId)
                .orElseThrow(() -> new McpToolException("Item not found: " + itemId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", entity.getName());
        result.put("enabled", entity.isEnabled());
        if (entity.getPublicData() != null) {
            result.put("publicData", entity.getPublicData());
        }
        if (entity.getServer() != null) {
            result.put("server", entity.getServer());
        }
        // Trading/price fields
        if (entity.getItemTier() != null)
            result.put("itemTier", entity.getItemTier().name());
        if (entity.getRarityCategory() != null)
            result.put("rarityCategory", entity.getRarityCategory().name());
        if (entity.getBasePrice() != null) result.put("basePrice", entity.getBasePrice());
        if (entity.getMaterialPrice() != null) result.put("materialPrice", entity.getMaterialPrice());
        if (entity.getCraftingCost() != null) result.put("craftingCost", entity.getCraftingCost());
        if (entity.getUsageBonus() != null) result.put("usageBonus", entity.getUsageBonus());
        if (entity.getRarityBonus() != null) result.put("rarityBonus", entity.getRarityBonus());
        return result;
    }

    @Tool(
            name = "create_item",
            description =
                    "Create or update an item. If no itemId is provided, one is auto-generated. All rendering properties (texture, scale, pose, etc.) are directly on the item.")
    public Map<String, Object> createItem(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Optional item ID. If not provided, an ID is auto-generated.", required = false)
                    String itemId,
            @ToolParam(description = "Item type identifier (e.g. 'iron_sword', 'health_potion')") String itemType,
            @ToolParam(
                            description =
                                    "Item category type (e.g. 'weapon', 'tool', 'food', 'potion', 'armor', 'material')")
                    String type,
            @ToolParam(description = "Display title (e.g. 'Iron Sword')") String title,
            @ToolParam(description = "Item description", required = false) String description,
            @ToolParam(description = "Texture asset path (e.g. 'textures/items/iron_sword.png')") String texture,
            @ToolParam(
                            description = "Player pose when holding (e.g. 'hold', 'eat', 'drink', 'sword', 'bow')",
                            required = false)
                    String pose,
            @ToolParam(description = "Horizontal scale factor (default 0.3)", required = false) Double scaleX,
            @ToolParam(description = "Vertical scale factor (default 0.3)", required = false) Double scaleY,
            @ToolParam(description = "Whether item is exclusive (default false)", required = false) Boolean exclusive,
            @ToolParam(
                            description =
                                    "Whether every piece is an item of its own with its own condition (true) or pieces are stacked (false). Default: unique if the type is weapon, armor or tool or if parameters has a wearingSlot, otherwise stacked",
                            required = false)
                    Boolean unique,
            @ToolParam(description = "Additional parameters as key-value pairs", required = false)
                    Map<String, String> parameters,
            @ToolParam(description = "Server-side parameters for gameplay configuration", required = false)
                    Map<String, String> server) {
        log.debug("MCP: Create item: worldId={}, itemId={}, itemType={}", worldId, itemId, itemType);

        if (Strings.isBlank(worldId)) {
            throw new McpToolException("worldId is required");
        }
        if (Strings.isBlank(itemType) || Strings.isBlank(title)) {
            throw new McpToolException("itemType and title are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        try {
            var builder = Item.builder()
                    .itemType(itemType)
                    .type(type)
                    .title(title)
                    .description(description)
                    .texture(texture)
                    .pose(pose != null ? pose : "hold")
                    .scaleX(scaleX != null ? scaleX : 0.3)
                    .scaleY(scaleY != null ? scaleY : 0.3)
                    .exclusive(exclusive)
                    .offset(List.of(0, 0, 0))
                    .parameters(parameters);

            if (!Strings.isBlank(itemId)) {
                builder.name(itemId);
            }

            WItem saved = itemService.create(wid, builder.build());
            Map<String, String> properties = server == null ? new LinkedHashMap<>() : new LinkedHashMap<>(server);
            if (unique != null) properties.put(RItemService.PROPERTY_UNIQUE, unique.toString());
            if (!properties.isEmpty()) {
                saved.setServer(properties);
                itemService.saveEntity(saved);
            }
            return Map.of(
                    "itemId", saved.getName(),
                    "worldId", saved.getWorldId(),
                    "status", "created");
        } catch (Exception e) {
            throw new McpToolException("Failed to create item: " + e.getMessage(), e);
        }
    }

    @Tool(
            name = "duplicate_item",
            description =
                    "Duplicate an existing item. Creates a new item with a new auto-generated itemId, copying all properties from the source item. Optionally override the title.")
    public Map<String, Object> duplicateItem(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Item ID of the existing item to duplicate") String itemId,
            @ToolParam(
                            description = "Optional new title for the duplicate. If blank, keeps the original title.",
                            required = false)
                    String title) {
        log.debug("MCP: Duplicate item: worldId={}, itemId={}, title={}", worldId, itemId, title);

        if (Strings.isBlank(worldId) || Strings.isBlank(itemId)) {
            throw new McpToolException("worldId and itemId are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        try {
            WItem duplicated = itemService.duplicate(wid, itemId, title);
            return Map.of(
                    "itemId",
                    duplicated.getName(),
                    "worldId",
                    duplicated.getWorldId(),
                    "sourceItemId",
                    itemId,
                    "status",
                    "duplicated");
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
    }

    @Tool(
            name = "update_items_by_type",
            description =
                    "Batch update parameters for all items matching a specific itemType. Merges the given parameters into each item's existing parameters.")
    public Map<String, Object> updateItemsByType(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "ItemType to match (e.g. 'sword_iron', 'armor_boots_gold')") String itemType,
            @ToolParam(description = "Parameters to merge into each matching item") Map<String, String> parameters) {
        log.debug("MCP: Update items by type: worldId={}, itemType={}, parameters={}", worldId, itemType, parameters);

        if (Strings.isBlank(worldId) || Strings.isBlank(itemType)) {
            throw new McpToolException("worldId and itemType are required");
        }
        if (parameters == null || parameters.isEmpty()) {
            throw new McpToolException("parameters are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        int count = itemService.updateParametersByItemType(wid, itemType, parameters);
        return Map.of(
                "worldId", worldId,
                "itemType", itemType,
                "updatedCount", count);
    }

    @Tool(
            name = "update_item",
            description =
                    "Update parameters, server properties, and/or trading fields on an existing item by itemId. Merges the given values into the item's existing maps. Trading fields (itemTier, rarityCategory, basePrice, etc.) are set directly. Unique items that already exist keep their own values.")
    public Map<String, Object> updateItem(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Item ID to update") String itemId,
            @ToolParam(description = "Parameters to merge into the item's public parameters", required = false)
                    Map<String, String> parameters,
            @ToolParam(
                            description =
                                    "Server-side parameters to merge into the item's server map (e.g. action, effects, or unique=true/false to make every piece an item of its own or to stack it)",
                            required = false)
                    Map<String, String> server,
            @ToolParam(
                            description =
                                    "Item tier: NONE, LEATHER, IRON, STEEL, SILVER, GOLD, MYTHRIL, ADAMANT, ORICHALCUM",
                            required = false)
                    String itemTier,
            @ToolParam(description = "Rarity: COMMON, UNCOMMON, RARE, EPIC, LEGENDARY, MYTHIC", required = false)
                    String rarityCategory,
            @ToolParam(description = "Base price in silver (overrides calculated value)", required = false)
                    Double basePrice,
            @ToolParam(description = "Material price component", required = false) Double materialPrice,
            @ToolParam(description = "Crafting cost component", required = false) Double craftingCost,
            @ToolParam(description = "Usage bonus component (combat stats, utility)", required = false)
                    Double usageBonus,
            @ToolParam(description = "Rarity bonus component", required = false) Double rarityBonus) {
        log.debug("MCP: Update item: worldId={}, itemId={}", worldId, itemId);

        if (Strings.isBlank(worldId) || Strings.isBlank(itemId)) {
            throw new McpToolException("worldId and itemId are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        WItem item = itemService
                .findByItemId(wid, itemId)
                .orElseThrow(() -> new McpToolException("Item not found: " + itemId));

        if (parameters != null && !parameters.isEmpty()) {
            if (item.getPublicData() != null) {
                var existing = item.getPublicData().getParameters();
                if (existing == null) {
                    item.getPublicData().setParameters(new LinkedHashMap<>(parameters));
                } else {
                    existing.putAll(parameters);
                }
            }
        }

        if (server != null && !server.isEmpty()) {
            if (item.getServer() == null) {
                item.setServer(new LinkedHashMap<>(server));
            } else {
                item.getServer().putAll(server);
            }
        }

        // Trading/price fields
        if (!Strings.isBlank(itemTier)) {
            try {
                item.setItemTier(
                        ItemTier.valueOf(itemTier.toUpperCase(Locale.ROOT).trim()));
            } catch (IllegalArgumentException e) {
                throw new McpToolException("Invalid itemTier: " + itemTier, e);
            }
        }
        if (!Strings.isBlank(rarityCategory)) {
            try {
                item.setRarityCategory(RarityCategory.valueOf(
                        rarityCategory.toUpperCase(Locale.ROOT).trim()));
            } catch (IllegalArgumentException e) {
                throw new McpToolException("Invalid rarityCategory: " + rarityCategory, e);
            }
        }
        if (basePrice != null) item.setBasePrice(basePrice);
        if (materialPrice != null) item.setMaterialPrice(materialPrice);
        if (craftingCost != null) item.setCraftingCost(craftingCost);
        if (usageBonus != null) item.setUsageBonus(usageBonus);
        if (rarityBonus != null) item.setRarityBonus(rarityBonus);

        itemService.saveEntity(item);

        return Map.of(
                "itemId", item.getName(),
                "worldId", item.getWorldId(),
                "status", "updated");
    }

    @Tool(
            name = "set_item_effect",
            description =
                    "Set the effect that all players nearby see when an item is used. Replaces an existing effect. Scripts of weapons: n:scrawl/weapon_beam.scrawl.json, weapon_slash, weapon_arrow, weapon_fireball, weapon_lightning, weapon_ground_circle, weapon_shockwave, weapon_heal.")
    public Map<String, Object> setItemEffect(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Item ID to change") String itemId,
            @ToolParam(
                            description =
                                    "Asset path of the scrawl script, e.g. 'n:scrawl/weapon_beam.scrawl.json'. Blank removes the effect.",
                            required = false)
                    String scriptId,
            @ToolParam(
                            description = "Parameters of the script, e.g. {\"color\":\"#ff7a1a\",\"radius\":3}",
                            required = false)
                    Map<String, Object> scriptParameters,
            @ToolParam(
                            description = "What the item aims at: ENTITY, BLOCK, BOTH, GROUND or ALL (default)",
                            required = false)
                    String actionTargeting,
            @ToolParam(
                            description = "Range in blocks, also for the attack. Items without a range reach 5 blocks.",
                            required = false)
                    Double range,
            @ToolParam(description = "No other shortcut can be used while the effect runs", required = false)
                    Boolean exclusive) {
        log.debug("MCP: Set item effect: worldId={}, itemId={}, scriptId={}", worldId, itemId, scriptId);

        if (Strings.isBlank(worldId) || Strings.isBlank(itemId)) {
            throw new McpToolException("worldId and itemId are required");
        }
        if (!Strings.isBlank(actionTargeting) && !TARGETING_MODES.contains(actionTargeting)) {
            throw new McpToolException(
                    "Invalid actionTargeting: " + actionTargeting + ", use one of " + TARGETING_MODES);
        }
        if (range != null && (range <= 0 || range > MAX_RANGE)) {
            throw new McpToolException("range must be between 0 and " + MAX_RANGE);
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));
        WItem item = itemService
                .findByItemId(wid, itemId)
                .orElseThrow(() -> new McpToolException("Item not found: " + itemId));
        Item publicData = item.getPublicData();
        if (publicData == null) {
            throw new McpToolException("Item has no public data: " + itemId);
        }

        publicData.setOnUseEffect(
                Strings.isBlank(scriptId)
                        ? null
                        : ScriptActionDefinition.builder()
                                .scriptId(scriptId)
                                .parameters(scriptParameters)
                                .build());
        if (!Strings.isBlank(actionTargeting)) {
            publicData.setActionTargeting(actionTargeting);
        }
        if (exclusive != null) {
            publicData.setExclusive(exclusive);
        }
        if (range != null) {
            Map<String, String> parameters = new LinkedHashMap<>();
            if (publicData.getParameters() != null) {
                parameters.putAll(publicData.getParameters());
            }
            parameters.put("range", String.valueOf(range));
            publicData.setParameters(parameters);
        }
        itemService.saveEntity(item);

        return Map.of(
                "itemId",
                item.getName(),
                "worldId",
                item.getWorldId(),
                "scriptId",
                Strings.isBlank(scriptId) ? "" : scriptId,
                "status",
                "updated");
    }

    @Tool(
            name = "rename_item",
            description =
                    "Rename the itemId of an existing item. The new itemId must not already exist in the same world.")
    public Map<String, Object> renameItem(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Current item ID") String oldItemId,
            @ToolParam(description = "New item ID") String newItemId) {
        log.debug("MCP: Rename item: worldId={}, oldItemId={}, newItemId={}", worldId, oldItemId, newItemId);

        if (Strings.isBlank(worldId) || Strings.isBlank(oldItemId) || Strings.isBlank(newItemId)) {
            throw new McpToolException("worldId, oldItemId, and newItemId are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        try {
            WItem renamed = itemService.renameItemId(wid, oldItemId, newItemId);
            return Map.of(
                    "oldItemId",
                    oldItemId,
                    "newItemId",
                    renamed.getName(),
                    "worldId",
                    renamed.getWorldId(),
                    "status",
                    "renamed");
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
    }

    @Tool(name = "delete_item", description = "Delete an item by its itemId.")
    public Map<String, Object> deleteItem(
            @ToolParam(description = "World ID or region (e.g. '@region:earth616')") String worldId,
            @ToolParam(description = "Item ID to delete") String itemId) {
        log.debug("MCP: Delete item: worldId={}, itemId={}", worldId, itemId);

        if (Strings.isBlank(worldId) || Strings.isBlank(itemId)) {
            throw new McpToolException("worldId and itemId are required");
        }

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        boolean deleted = itemService.delete(wid, itemId);
        if (!deleted) {
            throw new McpToolException("Item not found: " + itemId);
        }

        return Map.of("deleted", true, "itemId", itemId);
    }
}
