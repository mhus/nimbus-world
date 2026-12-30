package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.dto.ItemPlaceRequest;
import de.mhus.nimbus.world.generator.mcp.dto.PositionRequest;
import de.mhus.nimbus.world.shared.gameplay.DropLocation;
import de.mhus.nimbus.world.shared.layer.DropPlaceService;
import de.mhus.nimbus.world.shared.layer.ItemEditService;
import de.mhus.nimbus.world.shared.layer.ItemEditService.ItemPlace;
import de.mhus.nimbus.world.shared.layer.ItemEditService.PlacedItem;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Items that lie in a world and the places where players can drop them. */
@Component
@RequiredArgsConstructor
public class ItemPlaceTools implements McpToolBean {

    private static final String WORLD = "World, e.g. 'ymir:Mist'";
    private static final String EPOCH = "Epoch, default 0";

    private final ItemEditService itemEditService;
    private final DropPlaceService dropPlaceService;

    @Tool(
            name = "item_place",
            description =
                    "Put items into a world, players can pick them up. The position is the place of the item itself: one above the block it lies on, without a block there. A place holds one item, the same item may lie at many places. There are no drafts of items, they are visible at once.")
    public List<PlacedItem> place(
            @ToolParam(description = WORLD) String worldId,
            List<ItemPlaceRequest> items,
            @ToolParam(description = "true to replace items that lie there", required = false) Boolean replace,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return itemEditService.place(
                worldId,
                items.stream()
                        .map(item -> new ItemPlace(item.item(), new BlockPosition(item.x(), item.y(), item.z())))
                        .toList(),
                Boolean.TRUE.equals(replace),
                epoch);
    }

    @Tool(name = "item_place_list", description = "List the items that lie in a world with their positions.")
    public List<PlacedItem> list(
            @ToolParam(description = WORLD) String worldId,
            @ToolParam(description = "Name of an item, default all", required = false) String item,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return itemEditService.list(worldId, item, epoch);
    }

    @Tool(name = "item_place_move", description = "Move an item that lies in a world to another free place.")
    public PlacedItem move(
            @ToolParam(description = WORLD) String worldId,
            PositionRequest from,
            PositionRequest to,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return itemEditService.move(worldId, toPosition(from), toPosition(to), epoch);
    }

    @Tool(
            name = "item_place_remove",
            description = "Take items out of a world. Only the places are removed, the items stay defined.")
    public List<PlacedItem> remove(
            @ToolParam(description = WORLD) String worldId,
            List<PositionRequest> positions,
            @ToolParam(description = EPOCH, required = false) Integer epoch) {
        return itemEditService.remove(
                worldId, positions.stream().map(ItemPlaceTools::toPosition).toList(), epoch);
    }

    @Tool(
            name = "drop_place_set",
            description =
                    "Draft to make existing blocks places where players can drop the item they hold, e.g. a table or a pedestal. Dropped items can be picked up again. Use draft_commit with the returned layer.")
    public List<DropPlaceService.DropPlace> setDropPlace(
            @ToolParam(description = WORLD) String worldId,
            List<PositionRequest> positions,
            @ToolParam(description = "Where the item lies next to the block, default TOP", required = false)
                    DropLocation location,
            @ToolParam(
                            description =
                                    "Only items with this value in their parameter 'category' can be dropped, default all",
                            required = false)
                    String category,
            @ToolParam(description = "Path of the sound, default is a dropping item", required = false) String sound,
            @ToolParam(
                            description =
                                    "More parameters: condition, logic, e.g. \"state.shrine.west = '{item}'\". {item} is the name of the dropped item, and empty when it is taken away again",
                            required = false)
                    Map<String, String> serverInfo,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        return dropPlaceService.set(
                worldId,
                positions.stream().map(ItemPlaceTools::toPosition).toList(),
                new DropPlaceService.Options(location, category, sound, serverInfo),
                epoch);
    }

    private static BlockPosition toPosition(PositionRequest position) {
        return new BlockPosition(position.x(), position.y(), position.z());
    }
}
