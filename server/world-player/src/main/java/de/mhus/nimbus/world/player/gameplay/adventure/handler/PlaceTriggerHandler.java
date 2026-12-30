package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.LogicTriggerService;
import lombok.extern.slf4j.Slf4j;

/** Changes states of the Logic Machine when the player enters a place that has a trigger. */
@Slf4j
public class PlaceTriggerHandler {

    private final AdventureGameplay gameplay;

    public PlaceTriggerHandler(AdventureGameplay gameplay) {
        this.gameplay = gameplay;
    }

    public void checkPlaces(PlayerSession session, AdventureData data) {
        Vector3 position = session.getLastPosition();
        if (position == null || session.getWorldId() == null) return;

        Vector3 to = copy(position);
        Vector3 from = data.getLastTriggerPosition();
        data.setLastTriggerPosition(to);
        // A player that logs in inside a place has been there before
        if (from == null || from.equals(to)) return;

        String worldId = session.getWorldId().getId();
        try {
            for (LogicTriggerService.Trigger trigger :
                    gameplay.getLogicTriggerService().findEntered(worldId, session.getEpoch(), from, to)) {
                log.debug("Player {} entered place {} in world {}", session.getEntityId(), trigger.name(), worldId);
                gameplay.getWorldClientService()
                        .sendLogicEvent(
                                worldId, trigger.condition(), trigger.logic(), "session:" + session.getSessionId());
            }
        } catch (Exception e) {
            log.warn("Could not check the places of world {}: {}", worldId, e.getMessage());
        }
    }

    private static Vector3 copy(Vector3 position) {
        return Vector3.builder()
                .x(position.getX())
                .y(position.getY())
                .z(position.getZ())
                .build();
    }
}
