package de.mhus.nimbus.world.generator.mcp.dto;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.world.shared.world.SceneService;
import org.springframework.ai.tool.annotation.ToolParam;

/** A step of a scene. */
public record SceneStepRequest(
        @ToolParam(
                description =
                        "WALK (goes straight to x, z), TURN (lookAt or yaw), POSE (pose for some seconds), SAY (text in a bubble above the actor), WAIT (seconds, without an actor), CAMERA (optional: the players near see the scene from x, y, z, looking at lookAt or to yaw and pitch, until the next CAMERA or the end. Without x, y, z they get their own view back. Without an actor, the next step does not wait for it)")
        SceneService.Action action,

        @ToolParam(description = "Name of the entity", required = false)
        String actor,

        @ToolParam(description = "WALK: where to. CAMERA: where it is", required = false)
        Double x,

        @ToolParam(
                description =
                        "WALK: height at the end, default the ground. Give it under a roof or on a bridge. CAMERA: required",
                required = false)
        Double y,

        @ToolParam(description = "WALK: where to. CAMERA: where it is", required = false)
        Double z,

        @ToolParam(description = "WALK: blocks per second, default 2, or 5 with the pose RUN", required = false)
        Double speed,

        @ToolParam(
                description =
                        "POSE: e.g. WAVE, ATTACK, JUMP, CLAPPING, the model of the entity needs it in its poseMapping. WALK: WALK (default) or RUN",
                required = false)
        ENTITY_POSES pose,

        @ToolParam(
                description =
                        "How long, default 2 for POSE and a time to read the text for SAY. Not for WALK. CAMERA: time to glide there, default at once",
                required = false)
        Double seconds,

        @ToolParam(
                description = "SAY: text, also with several languages like '¶en=Ships!&de=Schiffe!'",
                required = false)
        String text,

        @ToolParam(description = "TURN, CAMERA: entity to look at, the camera follows it", required = false)
        String lookAt,

        @ToolParam(
                description = "TURN, CAMERA: direction in degrees, 0 north, 90 east, 180 south, 270 west",
                required = false)
        Double yaw,

        @ToolParam(description = "CAMERA: degrees downwards, together with yaw, default 0", required = false)
        Double pitch,

        @ToolParam(
                description =
                        "Begins together with the step before, e.g. a pose while speaking. Default: after all steps before",
                required = false)
        Boolean together) {

    public SceneService.Step toStep() {
        if ((x == null) != (z == null)) {
            throw new IllegalArgumentException("A place needs x and z");
        }
        return SceneService.Step.builder()
                .action(action)
                .actor(actor)
                .to(x == null ? null : new SceneService.Place(x, y, z))
                .speed(speed)
                .pose(pose)
                .seconds(seconds)
                .text(text)
                .lookAt(lookAt)
                .yaw(yaw)
                .pitch(pitch)
                .together(together)
                .build();
    }
}
