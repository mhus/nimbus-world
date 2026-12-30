package de.mhus.nimbus.world.generator.mcp.dto;

import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

public record PlantRequest(
        int x,
        int z,

        @ToolParam(
                description = "Name of a plant from plants_list, e.g. 'palm_tree'. Omit it for a blueprint",
                required = false)
        String plant,

        @ToolParam(
                description = "Flora the plant is taken from, if it looks different in some of them",
                required = false)
        String flora,

        @ToolParam(description = "Name of a blueprint from plants_list, instead of a plant", required = false)
        String blueprint,

        @ToolParam(
                description = "Parameters of the blueprint, e.g. {\"log\":\"r:palm_log\",\"leaves\":\"r:palm_leaves\"}",
                required = false)
        Map<String, String> parameters) {}
