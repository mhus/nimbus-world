package de.mhus.nimbus.world.life.scene;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Where the camera is in a scene, for the command sceneCamera of the client. Every client decides whether its player is
 * near enough, and the player can leave it at any time.
 *
 * @param worldId world the shots are in
 * @param shots   in their order
 * @param endsAt  milliseconds after the beginning
 */
public record SceneCamera(String worldId, List<Shot> shots, long endsAt) {

    /**
     * Without a place it is the view of the player.
     *
     * @param at      milliseconds after the beginning of the scene
     * @param seconds time to glide there, null to be there at once
     * @param lookAt  entity to look at, it is followed
     * @param yaw     direction in degrees if there is no entity
     * @param pitch   degrees downwards
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Shot(
            long at, Double seconds, Double x, Double y, Double z, String lookAt, Double yaw, Double pitch) {}
}
