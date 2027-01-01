package de.mhus.nimbus.world.shared.redis;

import de.mhus.nimbus.world.shared.gameplay.VitalType;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Publisher for vital delta broadcasts via Redis.
 *
 * Routes messages based on target entity ID:
 * - "@" prefix (player) -> channel "v.d.p"
 * - No "@" prefix (NPC/entity) -> channel "v.d.e"
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VitalDeltaPublisher {

    private static final String CHANNEL_PLAYER = "v.d.p";
    private static final String CHANNEL_ENTITY = "v.d.e";

    /** The strike waits a little longer than the warning is shown, for players with a slow connection */
    private static final double STRIKE_GRACE_SECONDS = 0.25;

    /** Who stands with the feet on the edge of the warning is out of it */
    private static final double STRIKE_EDGE = 0.3;

    private final WorldRedisMessagingService redisMessaging;
    private final ObjectMapper objectMapper;

    /**
     * Publish a single vital delta to the appropriate channel.
     *
     * @param worldId        World ID
     * @param targetEntityId Target entity (@ prefix = player, else = NPC)
     * @param vitalType      Vital type to modify
     * @param delta          Delta value (negative = damage, positive = heal)
     * @param sourceEntityId Entity that caused this delta
     */
    public void publishDelta(
            String worldId, String targetEntityId, VitalType vitalType, double delta, String sourceEntityId) {
        if (targetEntityId == null || vitalType == null || delta == 0) return;

        try {
            VitalDeltaBroadcastMessage message = VitalDeltaBroadcastMessage.builder()
                    .targetEntityId(targetEntityId)
                    .vitalType(vitalType.name())
                    .delta(delta)
                    .sourceEntityId(sourceEntityId)
                    .worldId(worldId)
                    .build();

            String json = objectMapper.writeValueAsString(message);
            String channel = targetEntityId.startsWith("@") ? CHANNEL_PLAYER : CHANNEL_ENTITY;
            redisMessaging.publish(worldId, channel, json);

            log.debug(
                    "Published vital delta: {} {} {} -> {} [source={}]",
                    vitalType,
                    delta,
                    targetEntityId,
                    channel,
                    sourceEntityId);

        } catch (Exception e) {
            log.error("Failed to publish vital delta for {} in world {}", targetEntityId, worldId, e);
        }
    }

    /**
     * Publish an attack to the appropriate channel.
     * The receiver will calculate actual damage using their own defense stats.
     *
     * @param worldId         World ID
     * @param targetEntityId  Target entity (@ prefix = player, else = NPC)
     * @param sourceEntityId  Entity that initiated the attack
     * @param physDmg         Physical raw damage
     * @param physAcc         Physical hit chance (0-1)
     * @param magDmg          Magical raw damage
     * @param magAcc          Magical hit chance (0-1)
     * @param critChance      Critical hit chance (0-1)
     * @param critMult        Critical hit multiplier (e.g. 1.5)
     */
    public void publishAttack(
            String worldId,
            String targetEntityId,
            String sourceEntityId,
            double physDmg,
            double physAcc,
            double magDmg,
            double magAcc,
            double critChance,
            double critMult) {
        publishAttack(
                worldId,
                targetEntityId,
                sourceEntityId,
                physDmg,
                physAcc,
                magDmg,
                magAcc,
                critChance,
                critMult,
                null,
                null);
    }

    /**
     * Publish an attack with source session ID and weapon item ID.
     */
    public void publishAttack(
            String worldId,
            String targetEntityId,
            String sourceEntityId,
            double physDmg,
            double physAcc,
            double magDmg,
            double magAcc,
            double critChance,
            double critMult,
            String sourceSessionId,
            String weaponItemId) {
        publishAttack(VitalDeltaBroadcastMessage.builder()
                .targetEntityId(targetEntityId)
                .sourceEntityId(sourceEntityId)
                .worldId(worldId)
                .physicalDamage(physDmg)
                .physicalAccuracy(physAcc)
                .magicalDamage(magDmg)
                .magicalAccuracy(magAcc)
                .critChance(critChance)
                .critMultiplier(critMult)
                .sourceSessionId(sourceSessionId)
                .weaponItemId(weaponItemId)
                .build());
    }

    /** Publish an attack on one target. */
    public void publishAttack(VitalDeltaBroadcastMessage attack) {
        String targetEntityId = attack.getTargetEntityId();
        if (targetEntityId == null) return;

        try {
            VitalDeltaBroadcastMessage message = attack.toBuilder()
                    .type(VitalDeltaBroadcastMessage.TYPE_ATTACK)
                    .build();

            String json = objectMapper.writeValueAsString(message);
            String channel = targetEntityId.startsWith("@") ? CHANNEL_PLAYER : CHANNEL_ENTITY;
            redisMessaging.publish(attack.getWorldId(), channel, json);

            log.debug(
                    "Published attack: {} -> {} [phys={}/{}, mag={}/{}, crit={}/{}]",
                    attack.getSourceEntityId(),
                    targetEntityId,
                    attack.getPhysicalDamage(),
                    attack.getPhysicalAccuracy(),
                    attack.getMagicalDamage(),
                    attack.getMagicalAccuracy(),
                    attack.getCritChance(),
                    attack.getCritMultiplier());

        } catch (Exception e) {
            log.error("Failed to publish attack for {} in world {}", targetEntityId, attack.getWorldId(), e);
        }
    }

    /**
     * Publish an attack on everything in an area. The receivers know the positions, they look for the targets.
     *
     * @param attack   Attack with center and radius, without a target
     * @param players  Whether players are attacked
     * @param entities Whether NPCs are attacked
     */
    public void publishAreaAttack(VitalDeltaBroadcastMessage attack, boolean players, boolean entities) {
        try {
            String json = objectMapper.writeValueAsString(attack.toBuilder()
                    .type(VitalDeltaBroadcastMessage.TYPE_AREA_ATTACK)
                    .targetEntityId(null)
                    .build());
            if (players) redisMessaging.publish(attack.getWorldId(), CHANNEL_PLAYER, json);
            if (entities) redisMessaging.publish(attack.getWorldId(), CHANNEL_ENTITY, json);

            log.debug(
                    "Published area attack: {} -> {} radius {} [players={}, entities={}]",
                    attack.getSourceEntityId(),
                    attack.getCenter(),
                    attack.getRadius(),
                    players,
                    entities);
        } catch (Exception e) {
            log.error(
                    "Failed to publish area attack of {} in world {}",
                    attack.getSourceEntityId(),
                    attack.getWorldId(),
                    e);
        }
    }

    /**
     * Publish an attack on an area that is announced: the strike comes after the delay and hits everybody who is
     * in the area then. It comes even if the attacker is gone by that time.
     *
     * @param delaySeconds Seconds the warning is shown, 0 = strike at once like any other area attack
     */
    public void publishAreaAttack(
            VitalDeltaBroadcastMessage attack, double delaySeconds, boolean players, boolean entities) {
        if (delaySeconds <= 0) {
            publishAreaAttack(attack, players, entities);
            return;
        }
        VitalDeltaBroadcastMessage strike = attack.toBuilder()
                .radius(Math.max(attack.getRadius() - STRIKE_EDGE, attack.getRadius() / 2))
                .sureHit(true)
                .build();
        long delayMs = Math.round((delaySeconds + STRIKE_GRACE_SECONDS) * 1000);
        CompletableFuture.delayedExecutor(delayMs, TimeUnit.MILLISECONDS)
                .execute(() -> publishAreaAttack(strike, players, entities));
    }

    /** Publish the result of an attack without a sound. */
    public void publishAttackResult(VitalDeltaBroadcastMessage attack, double damage) {
        publishAttackResult(attack, damage, null, 0, 0, 0);
    }

    /**
     * Publish the result of an attack back to the attacker, with optional sound.
     *
     * @param damage Actual damage dealt, 0 if missed
     */
    public void publishAttackResult(
            VitalDeltaBroadcastMessage attack,
            double damage,
            String soundUrl,
            double soundX,
            double soundY,
            double soundZ) {
        String worldId = attack.getWorldId();
        String attackerEntityId = attack.getSourceEntityId();
        String targetEntityId = attack.getTargetEntityId();
        boolean hit = damage != 0;
        if (attackerEntityId == null) return;

        try {
            var builder = VitalDeltaBroadcastMessage.builder()
                    .type(VitalDeltaBroadcastMessage.TYPE_ATTACK_RESULT)
                    .targetEntityId(attackerEntityId)
                    .sourceEntityId(targetEntityId)
                    .worldId(worldId)
                    .weaponItemId(attack.getWeaponItemId())
                    .attackId(attack.getAttackId())
                    .delta(damage);

            if (soundUrl != null && !soundUrl.isBlank()) {
                builder.soundUrl(soundUrl).soundX(soundX).soundY(soundY).soundZ(soundZ);
            }

            String json = objectMapper.writeValueAsString(builder.build());
            redisMessaging.publish(worldId, CHANNEL_PLAYER, json);

            log.debug(
                    "Published attack result: {} -> {} hit={} damage={} sound={}",
                    targetEntityId,
                    attackerEntityId,
                    hit,
                    damage,
                    soundUrl);

        } catch (Exception e) {
            log.error("Failed to publish attack result for {} in world {}", attackerEntityId, worldId, e);
        }
    }

    /**
     * Publish a revive request to a dead player.
     * The target player's gameplay will exit death state and restore vitals.
     *
     * @param worldId         World ID
     * @param targetEntityId  Dead player entity ID (@ prefix)
     * @param sourceEntityId  Player who is reviving (@ prefix)
     */
    public void publishRevive(String worldId, String targetEntityId, String sourceEntityId) {
        if (targetEntityId == null || sourceEntityId == null) return;

        try {
            VitalDeltaBroadcastMessage message = VitalDeltaBroadcastMessage.builder()
                    .type(VitalDeltaBroadcastMessage.TYPE_REVIVE)
                    .targetEntityId(targetEntityId)
                    .sourceEntityId(sourceEntityId)
                    .worldId(worldId)
                    .build();

            String json = objectMapper.writeValueAsString(message);
            String channel = targetEntityId.startsWith("@") ? CHANNEL_PLAYER : CHANNEL_ENTITY;
            redisMessaging.publish(worldId, channel, json);

            log.debug("Published revive: {} -> {}", sourceEntityId, targetEntityId);
        } catch (Exception e) {
            log.error("Failed to publish revive for {} in world {}", targetEntityId, worldId, e);
        }
    }

    /**
     * Publish a proximity notification to an entity.
     * Used when a player enters an NPC's attention range.
     * The entity decides whether to enter combat based on its properties.
     */
    public void publishProximity(String worldId, String targetEntityId, String sourceEntityId, String sourceSessionId) {
        if (targetEntityId == null || sourceEntityId == null) return;

        try {
            VitalDeltaBroadcastMessage message = VitalDeltaBroadcastMessage.builder()
                    .type(VitalDeltaBroadcastMessage.TYPE_PROXIMITY)
                    .targetEntityId(targetEntityId)
                    .sourceEntityId(sourceEntityId)
                    .sourceSessionId(sourceSessionId)
                    .worldId(worldId)
                    .build();

            String json = objectMapper.writeValueAsString(message);
            String channel = targetEntityId.startsWith("@") ? CHANNEL_PLAYER : CHANNEL_ENTITY;
            redisMessaging.publish(worldId, channel, json);

            log.debug("Published proximity: {} entered range of {}", sourceEntityId, targetEntityId);
        } catch (Exception e) {
            log.error("Failed to publish proximity for {} in world {}", targetEntityId, worldId, e);
        }
    }

    /**
     * Publish multiple vital deltas at once.
     *
     * @param deltas List of delta messages to publish
     */
    public void publishDeltas(List<VitalDeltaBroadcastMessage> deltas) {
        if (deltas == null || deltas.isEmpty()) return;

        for (VitalDeltaBroadcastMessage delta : deltas) {
            try {
                String json = objectMapper.writeValueAsString(delta);
                String channel = delta.getTargetEntityId().startsWith("@") ? CHANNEL_PLAYER : CHANNEL_ENTITY;
                redisMessaging.publish(delta.getWorldId(), channel, json);
            } catch (Exception e) {
                log.error(
                        "Failed to publish vital delta for {} in world {}",
                        delta.getTargetEntityId(),
                        delta.getWorldId(),
                        e);
            }
        }

        log.debug("Published {} vital deltas", deltas.size());
    }
}
