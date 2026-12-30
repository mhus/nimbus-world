package de.mhus.nimbus.world.life.service;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.logic.LogicEvent;
import de.mhus.nimbus.world.life.logic.LogicMachineService;
import de.mhus.nimbus.world.shared.world.LogicTriggerService;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Changes states of the Logic Machine when players defeat an entity that has a trigger. */
@Service
@RequiredArgsConstructor
@Slf4j
public class DefeatTriggerService {

    private static final String PLAYER_PREFIX = "@";

    private final LogicTriggerService triggerService;
    private final LogicMachineService logicMachineService;

    /** @param attackers players and entities that have attacked it */
    public void onDefeat(WorldId worldId, int epoch, WEntity entity, Set<String> attackers) {
        if (attackers.stream().noneMatch(attacker -> attacker.startsWith(PLAYER_PREFIX))) {
            return;
        }
        try {
            for (LogicTriggerService.Trigger trigger : triggerService.findDefeated(worldId.getId(), epoch, entity)) {
                log.debug("World {}: Entity {} fires trigger {}", worldId, entity.getName(), trigger.name());
                logicMachineService.processEventAsync(LogicEvent.builder()
                        .worldId(worldId.getId())
                        .condition(trigger.condition())
                        .eval(trigger.logic())
                        .source("defeat:" + entity.getName())
                        .build());
            }
        } catch (Exception e) {
            // The simulation has to go on
            log.error("World {}: Could not fire triggers of entity {}", worldId, entity.getName(), e);
        }
    }
}
