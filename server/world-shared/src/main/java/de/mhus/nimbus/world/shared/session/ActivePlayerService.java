package de.mhus.nimbus.world.shared.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Tells who is in which world right now and where, players as well as editors.
 */
@Service
@RequiredArgsConstructor
public class ActivePlayerService {

    private static final int FULL_CIRCLE = 360;

    private final WSessionService sessionService;
    private final WPlayerSessionService playerSessionService;
    private final WWorldInstanceService instanceService;

    /**
     * @param worldId  world without instance, the one that owns layers and models
     * @param instance complete id of the instance the player is in, null without instance
     * @param epoch    epoch the player sees, null if the instance is unknown
     * @param editor   true in the editor instance, which shows the world itself
     * @param position last known position, null if there is none
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActivePlayer(
            String playerId,
            String actor,
            String worldId,
            String instance,
            Integer epoch,
            boolean editor,
            Position position) {}

    /**
     * @param yaw direction in degrees, 0 to 360
     * @param at  time of the last update, players that do not move are updated rarely
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Position(double x, double y, double z, Double yaw, Instant at) {}

    /** Running sessions of players and editors, last active first. Session ids are secrets and not included. */
    public List<ActivePlayer> findActivePlayers() {
        return sessionService.findAll().stream()
                .filter(session -> session.getStatus() == WSessionStatus.RUNNING && !session.isServiceSession())
                .flatMap(session -> toActivePlayer(session).stream())
                .sorted(Comparator.comparing(
                        player -> player.position() == null
                                ? null
                                : player.position().at(),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    private Optional<ActivePlayer> toActivePlayer(WSession session) {
        return WorldId.of(session.getWorldId())
                .map(worldId -> new ActivePlayer(
                        session.getPlayerId(),
                        session.getActor(),
                        worldId.toBaseWorldId().getId(),
                        worldId.isInstance() ? worldId.getId() : null,
                        epochOf(worldId),
                        worldId.isEditorInstance(),
                        livePosition(session).or(() -> storedPosition(session)).orElse(null)));
    }

    private Integer epochOf(WorldId worldId) {
        if (!worldId.isInstance()) {
            return 0;
        }
        return instanceService
                .findByInstanceIdWithValidation(worldId.getId())
                .map(WWorldInstance::getEpoch)
                .orElse(null);
    }

    private Optional<Position> livePosition(WSession session) {
        return sessionService
                .getPosition(session.getId())
                .filter(WSessionPosition::hasPosition)
                .map(position -> new Position(
                        position.getX(),
                        position.getY(),
                        position.getZ(),
                        normalize(position.getYaw()),
                        position.getUpdatedAt()));
    }

    /** The live position expires after some minutes, the stored one remains. */
    private Optional<Position> storedPosition(WSession session) {
        return playerSessionService
                .loadSession(session.getWorldId(), session.getPlayerId())
                .filter(stored -> stored.getPosition() != null)
                .map(stored -> new Position(
                        stored.getPosition().getX(),
                        stored.getPosition().getY(),
                        stored.getPosition().getZ(),
                        stored.getRotation() == null
                                ? null
                                : normalize(stored.getRotation().getY()),
                        stored.getUpdatedAt()));
    }

    private static Double normalize(Double yaw) {
        return yaw == null ? null : ((yaw % FULL_CIRCLE) + FULL_CIRCLE) % FULL_CIRCLE;
    }
}
