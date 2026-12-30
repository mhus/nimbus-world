package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record AnimalRequest(
        int x,
        int z,

        @ToolParam(
                description = "Name of an animal from animals_list, e.g. 'deer'. Omit it for a model",
                required = false)
        String animal,

        @ToolParam(description = "Fauna the animal is taken from, if it is different in some of them", required = false)
        String fauna,

        @ToolParam(
                description =
                        "Model of an animal from animals_list, e.g. 'husky', instead of an animal. It lives on land",
                required = false)
        String model,

        @ToolParam(description = "Size of the herd, default 1", required = false)
        Integer count,

        @ToolParam(description = "Blocks they walk away from here, default: that of the animal", required = false)
        Double radius,

        @ToolParam(description = "Shown name, default: random ones", required = false)
        String title) {}
