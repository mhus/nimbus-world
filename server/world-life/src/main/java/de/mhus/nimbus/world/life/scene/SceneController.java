package de.mhus.nimbus.world.life.scene;

import de.mhus.nimbus.world.shared.world.ScenePlayback;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** For the other services, e.g. to try a scene. */
@RestController
@RequestMapping("/life/scenes")
@RequiredArgsConstructor
public class SceneController {

    private final ScenePlayer scenePlayer;

    /** @param worldId instance, with the zone if the scene belongs to one */
    public record PlayRequest(String worldId, String scene) {}

    @PostMapping("/play")
    public ResponseEntity<ScenePlayback> play(@RequestBody PlayRequest request) {
        if (StringUtils.isAnyBlank(request.worldId(), request.scene())) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(scenePlayer.play(request.worldId(), request.scene()));
    }
}
