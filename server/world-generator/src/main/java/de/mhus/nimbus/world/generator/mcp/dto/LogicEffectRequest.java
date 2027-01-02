package de.mhus.nimbus.world.generator.mcp.dto;

import java.util.Map;
import org.springframework.ai.tool.annotation.ToolParam;

/** An effect of a rule of the Logic Machine. */
public record LogicEffectRequest(
        @ToolParam(description = "state_update, block_status, apply_rule, epoch_switch or play_scene")
        String type,

        @ToolParam(
                description =
                        "state_update: state=value, e.g. {\"solved\":\"true\"}. block_status: blockKey 'x,y,z', value (open, closed or another status), defaultState (closed), toggleType (single, auto, group), toggleGroup, action, zone (name of the zone the block is in, default the main world). apply_rule: ruleName. epoch_switch: epoch, the number the instance goes to, never back. play_scene: scene, its name from scene_save, and zone if it belongs to one. All: delay in seconds")
        Map<String, String> parameters) {}
