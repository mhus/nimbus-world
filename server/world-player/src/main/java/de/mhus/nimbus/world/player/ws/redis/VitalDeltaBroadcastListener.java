package de.mhus.nimbus.world.player.ws.redis;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.adventure.handler.CombatHandler;
import de.mhus.nimbus.world.player.service.ClientService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.ws.SessionManager;
import de.mhus.nimbus.world.shared.gameplay.VitalType;
import de.mhus.nimbus.world.shared.gameplay.VitalValue;
import de.mhus.nimbus.world.shared.gameplay.WeaponUtil;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import jakarta.annotation.PostConstruct;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Listens for vital delta messages targeting players on this pod.
 * Channel pattern: world:*:v.d.p (player vital deltas)
 *
 * Receives deltas from other entities (players/NPCs) and applies them
 * to the targeted player's vitals. ATTACK messages are delegated to
 * AdventureGameplay for defence resolution.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VitalDeltaBroadcastListener {

    private final WorldRedisMessagingService redisMessaging;
    private final SessionManager sessionManager;
    private final ObjectMapper objectMapper;
    private final ClientService clientService;

    @PostConstruct
    public void subscribeToVitalDeltas() {
        redisMessaging.subscribeToAllWorlds("v.d.p", this::handleVitalDelta);
        log.info("Subscribed to player vital deltas for all worlds (pattern: world:*:v.d.p)");
    }

    private void handleVitalDelta(String topic, String message) {
        try {
            VitalDeltaBroadcastMessage msg = objectMapper.readValue(message, VitalDeltaBroadcastMessage.class);

            if (VitalDeltaBroadcastMessage.TYPE_AREA_ATTACK.equals(msg.getType())) {
                handleAreaAttack(msg);
                return;
            }

            if (msg.getTargetEntityId() == null) {
                log.warn("Invalid vital delta message: missing targetEntityId");
                return;
            }

            // Find the target player session on this pod
            PlayerSession targetSession = sessionManager.findByEntityId(msg.getTargetEntityId());
            if (targetSession == null) {
                log.trace("Vital delta target {} not found on this pod", msg.getTargetEntityId());
                return;
            }

            if (!(targetSession.getGameplayData() instanceof AdventureData data)) {
                log.trace("Target session {} has no AdventureData", msg.getTargetEntityId());
                return;
            }

            if (!(targetSession.getGameplay() instanceof AdventureGameplay adventureGameplay)) {
                log.trace("Target session {} has no AdventureGameplay", msg.getTargetEntityId());
                return;
            }

            String type = msg.getType();
            log.debug(
                    "Received vital delta: type={}, target={}, source={}",
                    type,
                    msg.getTargetEntityId(),
                    msg.getSourceEntityId());
            if (VitalDeltaBroadcastMessage.TYPE_ATTACK.equals(type)) {
                if (!WeaponUtil.isInReach(msg, targetSession.getLastPosition())) {
                    log.debug("{} is out of reach of {}", msg.getTargetEntityId(), msg.getSourceEntityId());
                    return;
                }
                adventureGameplay.handleIncomingAttack(
                        targetSession, data, WeaponUtil.atTarget(msg, targetSession.getLastPosition()));
            } else if (VitalDeltaBroadcastMessage.TYPE_ATTACK_RESULT.equals(type)) {
                handleAttackResult(targetSession, data, adventureGameplay, msg);
            } else if (VitalDeltaBroadcastMessage.TYPE_REVIVE.equals(type)) {
                adventureGameplay.handleIncomingRevive(targetSession, data, msg);
            } else {
                handleDelta(msg, data);
            }

        } catch (Exception e) {
            log.error("Failed to handle vital delta from topic {}: {}", topic, e.getMessage(), e);
        }
    }

    /**
     * Handle an attack on an area: every player in it is attacked except the attacker.
     * The game mode is checked for each of them.
     */
    private void handleAreaAttack(VitalDeltaBroadcastMessage msg) {
        for (PlayerSession session : sessionManager.getAllSessions().values()) {
            if (session.getEntityId() == null || session.getEntityId().equals(msg.getSourceEntityId())) continue;
            if (session.getWorldId() == null || !session.getWorldId().getId().equals(msg.getWorldId())) continue;
            if (!WeaponUtil.isInArea(msg.getCenter(), msg.getRadius(), session.getLastPosition())) continue;
            if (!(session.getGameplayData() instanceof AdventureData data) || data.getDeathTimestamp() > 0) continue;
            if (!(session.getGameplay() instanceof AdventureGameplay adventureGameplay)) continue;

            adventureGameplay.handleIncomingAttack(
                    session, data, WeaponUtil.atTargetInArea(msg, session.getEntityId(), session.getLastPosition()));
        }
    }

    private void handleAttackResult(
            PlayerSession session,
            AdventureData data,
            AdventureGameplay adventureGameplay,
            VitalDeltaBroadcastMessage msg) {
        boolean hit = msg.getDelta() != 0;
        // An area that lasts hits the same target again and again
        if (!data.isFirst(msg.getAttackId(), msg.getSourceEntityId() + (hit ? "/hit" : "/blocked"))) return;
        String texture = hit ? "n:textures/actions/attack_hit.png" : "n:textures/actions/attack_blocked.png";
        clientService.sendCommand(session, "flashImage", List.of(texture, "500", "0.5"));

        // Play NPC hit sound at position (if provided in message)
        if (msg.getSoundUrl() != null && !msg.getSoundUrl().isBlank()) {
            clientService.sendCommand(
                    session,
                    "playSoundAtPosition",
                    List.of(
                            msg.getSoundUrl(),
                            String.valueOf((int) msg.getSoundX()),
                            String.valueOf((int) msg.getSoundY()),
                            String.valueOf((int) msg.getSoundZ())));
        }

        // Successful attack: +1 skill experience
        if (hit) {
            adventureGameplay.addSkillExperienceForSession(session);
            adventureGameplay.wearWeapon(session, data, msg.getWeaponItemId(), msg.getAttackId());
            adventureGameplay.getCombatHandler().gainAdrenaline(data, msg.getAttackId(), CombatHandler.HIT_ADRENALINE);
        }

        log.debug(
                "Attack result for {}: {} (damage={}, sound={})",
                session.getEntityId(),
                hit ? "HIT" : "BLOCKED",
                msg.getDelta(),
                msg.getSoundUrl());
    }

    private void handleDelta(VitalDeltaBroadcastMessage msg, AdventureData data) {
        if (msg.getVitalType() == null) {
            log.warn("Invalid DELTA message: missing vitalType");
            return;
        }

        VitalType vitalType;
        try {
            vitalType = VitalType.valueOf(msg.getVitalType());
        } catch (IllegalArgumentException e) {
            log.warn("Unknown vital type in delta: {}", msg.getVitalType());
            return;
        }

        VitalValue vital = data.getVital(vitalType.vitalName());
        if (vital == null) {
            log.trace("Vital {} not found on target {}", vitalType.vitalName(), msg.getTargetEntityId());
            return;
        }

        vital.setCurrent(vital.getCurrent() + msg.getDelta());
        vital.clamp();

        log.debug(
                "Applied vital delta to {}: {} {} (from {}), now {}",
                msg.getTargetEntityId(),
                vitalType,
                msg.getDelta(),
                msg.getSourceEntityId(),
                vital.getCurrent());
    }
}
