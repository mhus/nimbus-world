package de.mhus.nimbus.world.life.behavior;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.movement.BlockBasedMovement;
import de.mhus.nimbus.world.life.util.EntityServerData;
import de.mhus.nimbus.world.shared.gameplay.AreaTiming;
import de.mhus.nimbus.world.shared.gameplay.CombatStrategy;
import de.mhus.nimbus.world.shared.gameplay.DamageType;
import de.mhus.nimbus.world.shared.gameplay.EntityCombatData;
import de.mhus.nimbus.world.shared.gameplay.Paralysis;
import de.mhus.nimbus.world.shared.gameplay.WeaponRange;
import de.mhus.nimbus.world.shared.gameplay.WeaponUtil;
import de.mhus.nimbus.world.shared.redis.EffectTriggerPublisher;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.redis.VitalDeltaPublisher;
import de.mhus.nimbus.world.shared.session.WSessionPosition;
import de.mhus.nimbus.world.shared.session.WSessionService;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Generates combat pathways for entities in combat mode.
 *
 * Strategies:
 * - FLEE: Run away from nearest attacker
 * - ATTACK_FLEE: Attack once, then flee
 * - ATTACK_REPEAT: Run towards attacker, attack, repeat
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CombatBehaviorHandler {

    private static final int FLEE_WAYPOINTS = 4;
    private static final int ATTACK_WAYPOINTS = 3;
    private static final double DEFAULT_ATTACK_RANGE = 0.5;
    private static final double FLEE_SPEED_MULTIPLIER = 1.5;

    /** Nobody releases a key, effects like a beam end after this time */
    private static final double EFFECT_HOLD_SECONDS = 0.8;

    private static final long ATTACK_POSE_MS = 500;
    private static final long ATTACK_MS = 1500;

    /** Between the strike of an announced attack and the next warning, the ground must not be full of them */
    private static final long ANNOUNCED_ATTACK_PAUSE_MS = 2000;

    private final BlockBasedMovement blockMovement;
    private final WSessionService sessionService;
    private final VitalDeltaPublisher vitalDeltaPublisher;
    private final EffectTriggerPublisher effectTriggerPublisher;
    private final WWorldService worldService;

    /**
     * Generate a combat pathway based on entity strategy and attacker positions.
     *
     * @return EntityPathway or null if no valid pathway could be generated
     */
    public EntityPathway generateCombatPathway(
            WEntity entity, SimulationState state, long currentTime, WorldId worldId, int epoch) {
        CombatStrategy strategy = state.getCombatStrategy();
        if (strategy == null) strategy = CombatStrategy.FLEE;

        // Find nearest attacker position
        Vector3 attackerPos = findNearestAttackerPosition(state);
        if (attackerPos == null) {
            log.debug("No attacker position found for entity {}, exiting combat", entity.getName());
            state.exitCombat();
            return null;
        }

        Vector3 entityPos = entity.getPosition();
        if (entityPos == null) return null;

        // Check if attacker is too far away — exit combat
        double maxRange = EntityServerData.getDouble(entity, "combat_maxRange", 30.0);
        double distToAttacker = distance(entityPos, attackerPos);
        if (distToAttacker > maxRange) {
            log.debug(
                    "World {}: Entity {} attacker too far (dist={}, max={}), exiting combat",
                    worldId,
                    entity.getName(),
                    String.format("%.1f", distToAttacker),
                    maxRange);
            state.exitCombat();
            return null;
        }

        return switch (strategy) {
            case FLEE -> generateFleePathway(entity, state, entityPos, attackerPos, currentTime, worldId, epoch);
            case ATTACK_FLEE ->
                generateAttackFleePathway(entity, state, entityPos, attackerPos, currentTime, worldId, epoch);
            case ATTACK_REPEAT ->
                generateAttackRepeatPathway(entity, state, entityPos, attackerPos, currentTime, worldId, epoch);
        };
    }

    /**
     * FLEE: Generate pathway running away from attacker.
     */
    private EntityPathway generateFleePathway(
            WEntity entity,
            SimulationState state,
            Vector3 entityPos,
            Vector3 attackerPos,
            long currentTime,
            WorldId worldId,
            int epoch) {
        if (state.isParalyzed(Paralysis.MOVE)) return generateWatchPathway(entity, entityPos, attackerPos, currentTime);
        Vector3 fleeDirection = calculateFleeDirection(entityPos, attackerPos);
        double speed = (entity.getSpeed() != null ? entity.getSpeed() : 1.0) * FLEE_SPEED_MULTIPLIER;

        List<Waypoint> waypoints = blockMovement.generatePathway(
                worldId, entityPos, fleeDirection, FLEE_WAYPOINTS, speed, currentTime, epoch);

        if (waypoints.isEmpty()) return null;

        // Set pose to RUN for fleeing
        waypoints.forEach(wp -> wp.setPose(ENTITY_POSES.RUN));

        return EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .waypoints(waypoints)
                .isLooping(false)
                .idlePose(ENTITY_POSES.IDLE)
                .build();
    }

    /**
     * ATTACK_FLEE: Attack once, then flee.
     */
    private EntityPathway generateAttackFleePathway(
            WEntity entity,
            SimulationState state,
            Vector3 entityPos,
            Vector3 attackerPos,
            long currentTime,
            WorldId worldId,
            int epoch) {
        double attackRange = getAttackRange(entity, state);
        if (state.getCombatAttackCount() == 0) {
            // First phase: move towards attacker and attack
            double distance = distance(entityPos, attackerPos);
            if (distance <= attackRange) {
                if (state.isParalyzed(Paralysis.FIGHT)) {
                    return generateWatchPathway(entity, entityPos, attackerPos, currentTime);
                }
                performAttack(entity, state, entityPos, attackerPos, worldId);
                state.setCombatAttackCount(1);
                return generateAttackInPlacePathway(entity, state, entityPos, attackerPos, currentTime);
            }
            EntityPathway attackPathway =
                    generateApproachPathway(entity, state, entityPos, attackerPos, currentTime, worldId, epoch);
            return attackPathway;
        } else {
            // Second phase: flee
            return generateFleePathway(entity, state, entityPos, attackerPos, currentTime, worldId, epoch);
        }
    }

    /**
     * ATTACK_REPEAT: Run towards attacker, attack, repeat.
     */
    private EntityPathway generateAttackRepeatPathway(
            WEntity entity,
            SimulationState state,
            Vector3 entityPos,
            Vector3 attackerPos,
            long currentTime,
            WorldId worldId,
            int epoch) {
        double attackRange = getAttackRange(entity, state);
        double distance = distance(entityPos, attackerPos);

        if (distance > attackRange) {
            // Move towards attacker
            return generateApproachPathway(entity, state, entityPos, attackerPos, currentTime, worldId, epoch);
        } else if (currentTime < state.getNextAttackTime() || state.isParalyzed(Paralysis.FIGHT)) {
            // In range, but it cannot fight or the last attack was announced or still lasts
            return generateWatchPathway(entity, entityPos, attackerPos, currentTime);
        } else {
            // In range: attack and stay close
            state.setCombatAttackCount(state.getCombatAttackCount() + 1);
            performAttack(entity, state, entityPos, attackerPos, worldId);
            double areaSeconds = AreaTiming.of(state.getWeapon()).total();
            if (areaSeconds > 0) {
                state.setNextAttackTime(currentTime + Math.round(areaSeconds * 1000) + ANNOUNCED_ATTACK_PAUSE_MS);
            }
            return generateAttackInPlacePathway(entity, state, entityPos, attackerPos, currentTime);
        }
    }

    /**
     * Generate pathway approaching the attacker.
     */
    private EntityPathway generateApproachPathway(
            WEntity entity,
            SimulationState state,
            Vector3 entityPos,
            Vector3 attackerPos,
            long currentTime,
            WorldId worldId,
            int epoch) {
        if (state.isParalyzed(Paralysis.MOVE)) return generateWatchPathway(entity, entityPos, attackerPos, currentTime);
        Vector3 direction = calculateDirectionTowards(entityPos, attackerPos);
        double speed = entity.getSpeed() != null ? entity.getSpeed() : 1.0;

        // Limit approach distance to not overshoot
        double distance = distance(entityPos, attackerPos);
        int waypointCount = Math.min(ATTACK_WAYPOINTS, (int) Math.ceil(distance / 2.5));
        if (waypointCount < 1) waypointCount = 1;

        List<Waypoint> waypoints =
                blockMovement.generatePathway(worldId, entityPos, direction, waypointCount, speed, currentTime, epoch);

        if (waypoints.isEmpty()) return null;

        // Set pose to RUN for approaching
        waypoints.forEach(wp -> wp.setPose(ENTITY_POSES.RUN));

        return EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .waypoints(waypoints)
                .isLooping(false)
                .idlePose(ENTITY_POSES.IDLE)
                .build();
    }

    /**
     * Generate short attack pathway (entity stays in place, faces attacker, plays attack pose).
     * An announced attack keeps the entity there until it strikes.
     */
    private EntityPathway generateAttackInPlacePathway(
            WEntity entity, SimulationState state, Vector3 entityPos, Vector3 attackerPos, long currentTime) {
        long duration = Math.max(ATTACK_MS, getAttackDelayMs(state));
        return generateInPlacePathway(
                entity,
                currentTime,
                List.of(
                        createWaypoint(entityPos, attackerPos, ENTITY_POSES.ATTACK, currentTime + ATTACK_POSE_MS),
                        // Brief idle after attack
                        createWaypoint(entityPos, attackerPos, ENTITY_POSES.IDLE, currentTime + duration)));
    }

    /** Stay and look at the attacker */
    private EntityPathway generateWatchPathway(
            WEntity entity, Vector3 entityPos, Vector3 attackerPos, long currentTime) {
        return generateInPlacePathway(
                entity,
                currentTime,
                List.of(createWaypoint(entityPos, attackerPos, ENTITY_POSES.IDLE, currentTime + ATTACK_POSE_MS)));
    }

    private EntityPathway generateInPlacePathway(WEntity entity, long currentTime, List<Waypoint> waypoints) {
        return EntityPathway.builder()
                .entityId(entity.getName())
                .startAt(currentTime)
                .waypoints(waypoints)
                .isLooping(false)
                .idlePose(ENTITY_POSES.IDLE)
                .build();
    }

    /** Waypoint at the place of the entity, it faces the attacker */
    private Waypoint createWaypoint(Vector3 entityPos, Vector3 attackerPos, ENTITY_POSES pose, long timestamp) {
        return Waypoint.builder()
                .timestamp(timestamp)
                .target(Vector3.builder()
                        .x(entityPos.getX())
                        .y(entityPos.getY())
                        .z(entityPos.getZ())
                        .build())
                .rotation(calculateRotationTowards(entityPos, attackerPos))
                .pose(pose)
                .build();
    }

    private long getAttackDelayMs(SimulationState state) {
        return Math.round(AreaTiming.of(state.getWeapon()).delay() * 1000);
    }

    /**
     * Perform an attack against the nearest attacker player.
     * Publishes attack via VitalDeltaPublisher to the player channel.
     */
    private void performAttack(
            WEntity entity, SimulationState state, Vector3 entityPos, Vector3 attackerPos, WorldId worldId) {
        EntityCombatData combatData = state.getCombatData();
        if (combatData == null) return;

        // Find nearest attacker entityId
        String targetEntityId = findNearestAttackerEntityId(state);
        if (targetEntityId == null) return;

        publishWeaponEffect(entity, state, entityPos, targetEntityId, attackerPos, worldId);

        Map<DamageType, Double> damages = new EnumMap<>(DamageType.class);
        for (DamageType type : DamageType.values()) {
            damages.put(type, combatData.getEffective(type.damageStat()));
        }
        String weaponItemId = combatData.getWeaponItemId();

        // The entity keeps its distance itself, only the hit chance depends on it
        double distanceFactor = WeaponUtil.isRanged(state.getWeapon())
                ? WeaponRange.of(state.getWeapon()).accuracyAt(WeaponUtil.distance(entityPos, attackerPos))
                : 1;
        VitalDeltaBroadcastMessage attack = VitalDeltaBroadcastMessage.builder()
                .attackId(UUID.randomUUID().toString())
                .worldId(worldId.getId())
                .sourceEntityId(entity.getName())
                .damages(damages)
                .physicalAccuracy(combatData.getEffective(DamageType.PHYSICAL.accuracyStat()) * distanceFactor)
                .magicalAccuracy(combatData.getEffective(DamageType.MAGICAL.accuracyStat()) * distanceFactor)
                .critChance(combatData.getEffective("critChance"))
                .critMultiplier(combatData.getEffective("critMultiplier"))
                .weaponItemId(weaponItemId)
                .dot(WeaponUtil.getDot(state.getWeapon()))
                .hitEffects(WeaponUtil.getHitEffects(state.getWeapon()))
                .build();
        double areaRadius = WeaponUtil.getAreaRadius(state.getWeapon());
        if (areaRadius > 0) {
            // NPCs do not hurt each other
            vitalDeltaPublisher.publishAreaAttack(
                    attack.toBuilder()
                            .center(attackerPos)
                            .radius(areaRadius)
                            .areaFalloff(WeaponUtil.getAreaFalloff(state.getWeapon()))
                            .build(),
                    AreaTiming.of(state.getWeapon()),
                    true,
                    false);
            return;
        }

        vitalDeltaPublisher.publishAttack(
                attack.toBuilder().targetEntityId(targetEntityId).build());

        log.debug(
                "Entity {} attacked player {} with weapon {}: {}",
                entity.getName(),
                targetEntityId,
                weaponItemId,
                damages);
    }

    /**
     * Show the effect of the weapon to all players nearby, whether the attack hits or not.
     */
    private void publishWeaponEffect(
            WEntity entity,
            SimulationState state,
            Vector3 entityPos,
            String targetEntityId,
            Vector3 targetPos,
            WorldId worldId) {
        WItem weapon = state.getWeapon();
        if (weapon == null
                || weapon.getPublicData() == null
                || weapon.getPublicData().getOnUseEffect() == null) return;

        worldService
                .getByWorldId(worldId)
                .ifPresent(world -> effectTriggerPublisher.publishEffect(
                        worldId.getId(),
                        world.getPublicData().getChunkSize(),
                        weapon.getPublicData().getOnUseEffect(),
                        new EffectTriggerPublisher.Subject(entity.getName(), entityPos),
                        new EffectTriggerPublisher.Subject(targetEntityId, targetPos),
                        Map.of("hold", EFFECT_HOLD_SECONDS)));
    }

    /**
     * Distance to attack from. A ranged weapon is used from its own range, the entity does not come closer.
     */
    private double getAttackRange(WEntity entity, SimulationState state) {
        return WeaponUtil.isRanged(state.getWeapon())
                ? WeaponRange.of(state.getWeapon()).max()
                : EntityServerData.getDouble(entity, "combat_attackRange", DEFAULT_ATTACK_RANGE);
    }

    /**
     * Find the entityId of the nearest attacker.
     */
    private String findNearestAttackerEntityId(SimulationState state) {
        Vector3 entityPos = state.getEntity().getPosition();
        if (entityPos == null) return null;

        String nearestId = null;
        double nearestDist = Double.MAX_VALUE;

        for (Map.Entry<String, String> entry : state.getAttackerSessions().entrySet()) {
            String attackerEntityId = entry.getKey();
            String sessionId = entry.getValue();
            var posOpt = sessionService.getPosition(sessionId);
            if (posOpt.isEmpty()) continue;

            WSessionPosition pos = posOpt.get();
            if (pos.getX() == null || pos.getY() == null || pos.getZ() == null) continue;

            double dist =
                    distance(entityPos.getX(), entityPos.getY(), entityPos.getZ(), pos.getX(), pos.getY(), pos.getZ());

            if (dist < nearestDist) {
                nearestDist = dist;
                nearestId = attackerEntityId;
            }
        }

        return nearestId;
    }

    /**
     * Find the position of the nearest attacker by looking up session positions in Redis.
     */
    private Vector3 findNearestAttackerPosition(SimulationState state) {
        Vector3 entityPos = state.getEntity().getPosition();
        if (entityPos == null) return null;

        Vector3 nearest = null;
        double nearestDist = Double.MAX_VALUE;

        for (Map.Entry<String, String> entry : state.getAttackerSessions().entrySet()) {
            String sessionId = entry.getValue();
            var posOpt = sessionService.getPosition(sessionId);
            if (posOpt.isEmpty()) continue;

            WSessionPosition pos = posOpt.get();
            if (pos.getX() == null || pos.getY() == null || pos.getZ() == null) continue;

            double dist =
                    distance(entityPos.getX(), entityPos.getY(), entityPos.getZ(), pos.getX(), pos.getY(), pos.getZ());

            if (dist < nearestDist) {
                nearestDist = dist;
                nearest = Vector3.builder()
                        .x(pos.getX())
                        .y(pos.getY())
                        .z(pos.getZ())
                        .build();
            }
        }

        return nearest;
    }

    private Vector3 calculateFleeDirection(Vector3 from, Vector3 attacker) {
        double dx = from.getX() - attacker.getX();
        double dz = from.getZ() - attacker.getZ();
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 0.01) {
            // Attacker is at same position, pick random direction
            return blockMovement.getRandomDirection();
        }
        return Vector3.builder().x(dx / length).y(0.0).z(dz / length).build();
    }

    private Vector3 calculateDirectionTowards(Vector3 from, Vector3 to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 0.01) {
            return Vector3.builder().x(0.0).y(0.0).z(1.0).build();
        }
        return Vector3.builder().x(dx / length).y(0.0).z(dz / length).build();
    }

    private Rotation calculateRotationTowards(Vector3 from, Vector3 to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double yawRad = Math.atan2(dx, dz);
        Rotation rotation = new Rotation();
        rotation.setY(Math.toDegrees(yawRad));
        rotation.setP(0.0);
        return rotation;
    }

    private double distance(Vector3 a, Vector3 b) {
        return distance(a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ());
    }

    private double distance(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double dz = z2 - z1;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
