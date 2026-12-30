package de.mhus.nimbus.world.generator.mcp.dto;

import org.springframework.ai.tool.annotation.ToolParam;

public record QuestStageRequest(
        @ToolParam(description = "Value of the state in this stage, a word like 'open'")
        String value,

        @ToolParam(
                description =
                        "What the player has to do, shown on the screen, {package.name} is the value of a state. Omit it to show nothing",
                required = false)
        String target,

        @ToolParam(description = "true if the quest is done with this stage", required = false)
        Boolean finished) {}
