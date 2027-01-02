package de.mhus.nimbus.world.life.scene;

import de.mhus.nimbus.shared.engine.EngineMapper;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.service.SimulatorService;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Gives the entities of this pod their parts of a scene. */
@Service
@RequiredArgsConstructor
public class SceneListener {

    private final WorldRedisMessagingService redisMessaging;
    private final SimulatorService simulatorService;
    private final EngineMapper engineMapper;

    @PostConstruct
    public void initialize() {
        redisMessaging.subscribeToAllWorlds(ScenePartsMessage.CHANNEL, (topic, message) -> begin(message));
    }

    private void begin(String json) {
        ScenePartsMessage message = engineMapper.readValue(json, ScenePartsMessage.class);
        WorldId worldId = WorldId.unchecked(message.worldId());
        message.parts().forEach(part -> simulatorService.joinScene(worldId, part));
    }
}
