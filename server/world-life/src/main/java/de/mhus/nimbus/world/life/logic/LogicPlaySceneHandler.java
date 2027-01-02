package de.mhus.nimbus.world.life.logic;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.scene.ScenePlayer;
import de.mhus.nimbus.world.shared.world.LogicEditService;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * Effect handler that plays a scene. It changes no state, the story goes on without waiting for the scene and also if
 * it can not be played.
 *
 * Parameters:
 * - scene: name of the scene (required)
 * - zone:  zone the scene belongs to, default the main world
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LogicPlaySceneHandler implements LogicEffectHandler {

    private final ScenePlayer scenePlayer;

    @Override
    public Set<String> execute(Map<String, String> parameters, LogicContext context) {
        String zone = parameters.get(LogicEditService.PARAM_ZONE);
        String worldId = StringUtils.isBlank(zone)
                ? context.getWorldId()
                : WorldId.unchecked(context.getWorldId()).inZone(zone.trim()).getId();
        try {
            scenePlayer.play(worldId, parameters.get("scene").trim());
        } catch (Exception e) {
            log.error("World {}: Scene {} can not be played", worldId, parameters.get("scene"), e);
        }
        return Set.of();
    }

    @Override
    public String getType() {
        return LogicEditService.PLAY_SCENE;
    }
}
