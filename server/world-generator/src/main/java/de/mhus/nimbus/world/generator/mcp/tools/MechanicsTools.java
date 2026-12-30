package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.dto.PositionRequest;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.OpenableService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Blocks that do something when a player uses them. */
@Component
@RequiredArgsConstructor
public class MechanicsTools implements McpToolBean {

    private final OpenableService openableService;

    @Tool(
            name = "openable_set",
            description =
                    "Draft to make existing blocks usable as doors, windows, gates or trapdoors: solid while closed, players open and close them. Includes the other half of a door. Place the blocks first, e.g. with model_edit_blocks, drafts are fine. Use draft_commit with the returned layer, a commit can be undone with ground_undo or model_undo.")
    public List<OpenableService.Openable> set(
            @ToolParam(description = "World, e.g. 'ymir:Mist'") String worldId,
            List<PositionRequest> positions,
            @ToolParam(
                            description =
                                    "Look while open. Default TYPE: as the block type defines it. MIRRORED: hinge at the other side, for the second wing. TURNED, TURNED_BACK: turned by 90 degrees around its center. HIDDEN: not visible, e.g. for a secret door",
                            required = false)
                    OpenableService.Opening opening,
            @ToolParam(description = "Sound of a door or a window, default from the block type", required = false)
                    OpenableService.Kind kind,
            @ToolParam(description = "true to open all of them at once, only within a chunk", required = false)
                    Boolean together,
            @ToolParam(
                            description =
                                    "More parameters: value (toggle, open, close), defaultDoorState, condition, logic, sound_open, sound_close",
                            required = false)
                    Map<String, String> serverInfo,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        return openableService.set(
                worldId,
                positions.stream()
                        .map(position -> new BlockPosition(position.x(), position.y(), position.z()))
                        .toList(),
                new OpenableService.Options(opening, kind, Boolean.TRUE.equals(together), serverInfo),
                epoch);
    }
}
