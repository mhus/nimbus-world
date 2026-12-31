package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.dto.BlockAreaRequest;
import de.mhus.nimbus.world.generator.mcp.dto.PositionRequest;
import de.mhus.nimbus.world.shared.layer.CollectRule;
import de.mhus.nimbus.world.shared.layer.CollectableService;
import de.mhus.nimbus.world.shared.layer.CollectableService.Area;
import de.mhus.nimbus.world.shared.layer.CollectableService.CollectResult;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Resources that players collect from blocks. */
@Component
@RequiredArgsConstructor
public class CollectTools implements McpToolBean {

    private static final String POSITIONS = "Positions of the blocks, or pass an area";
    private static final String AREA = "All blocks of some types in an area of a GROUND layer, instead of positions";

    private final CollectableService collectableService;

    @Tool(
            name = "collectable_set",
            description =
                    "Draft to let players collect something from existing blocks, e.g. mushrooms, or ore from a stone. Afterwards a block is empty for all players of the instance until the cooldown is over. It needs a look for that: the state 'empty' of its block type (block_type_save) or emptyBlock. Generated plants get it from 'collect' in their flora. Use draft_commit with the returned layers.")
    public CollectResult set(
            @ToolParam(description = "World, e.g. 'ymir:Mist'") String worldId,
            @ToolParam(description = POSITIONS, required = false) List<PositionRequest> positions,
            @ToolParam(description = AREA, required = false) BlockAreaRequest area,
            @ToolParam(
                            description =
                                    "probability in percent:item:quantity, separated by commas, e.g. '100:apple:1,10:_gold_:5'. Instead of an item also _gold_, _silver_, _exp_, _skill_")
                    String reward,
            @ToolParam(description = "Seconds until it is there again, default 600, 0 for always", required = false)
                    Integer cooldown,
            @ToolParam(
                            description =
                                    "Block type to turn the blocks into, e.g. 'r:iron_ore' for a stone. They keep their shape",
                            required = false)
                    String block,
            @ToolParam(
                            description =
                                    "Block type they look like while they are empty, '0' for invisible. Default: as their block type defines it",
                            required = false)
                    String emptyBlock,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        CollectableService.Options options =
                new CollectableService.Options(new CollectRule(reward, cooldown, null), block, emptyBlock);
        return isArea(positions, area)
                ? collectableService.set(worldId, toArea(area), options, epoch)
                : collectableService.set(worldId, toPositions(positions), options, epoch);
    }

    @Tool(
            name = "collectable_remove",
            description =
                    "Draft to make collectable blocks normal ones again, they stay where they are. Use draft_commit with the returned layers.")
    public CollectResult remove(
            @ToolParam(description = "World, e.g. 'ymir:Mist'") String worldId,
            @ToolParam(description = POSITIONS, required = false) List<PositionRequest> positions,
            @ToolParam(description = AREA, required = false) BlockAreaRequest area,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        return isArea(positions, area)
                ? collectableService.remove(worldId, toArea(area), epoch)
                : collectableService.remove(worldId, toPositions(positions), epoch);
    }

    private static boolean isArea(List<PositionRequest> positions, BlockAreaRequest area) {
        if ((positions == null || positions.isEmpty()) == (area == null)) {
            throw new McpToolException("Pass either positions or an area");
        }
        return area != null;
    }

    private static List<BlockPosition> toPositions(List<PositionRequest> positions) {
        return positions.stream()
                .map(position -> new BlockPosition(position.x(), position.y(), position.z()))
                .toList();
    }

    private static Area toArea(BlockAreaRequest area) {
        return new Area(area.layer(), area.x(), area.z(), area.sizeX(), area.sizeZ(), area.blocks());
    }
}
