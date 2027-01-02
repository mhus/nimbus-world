package de.mhus.nimbus.world.shared.redis;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.gameplay.DamageType;
import de.mhus.nimbus.world.shared.gameplay.WeaponRange;
import java.util.Map;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.Singular;

/**
 * Message for broadcasting vital deltas to remote entities.
 *
 * Routing by targetEntityId:
 * - "@" prefix -> Channel "v.d.p" (player, handled by world-player)
 * - No "@" prefix -> Channel "v.d.e" (entity, handled by world-life)
 *
 * Redis channel: world:{worldId}:v.d.p or world:{worldId}:v.d.e
 *
 * Message types:
 * - "DELTA": Direct vital modification (heal, DoT). Uses vitalType + delta.
 * - "ATTACK": Attack broadcast. Receiver calculates damage using own defense stats.
 * - "AREA_ATTACK": Attack on everything in a sphere. The receiver looks for the targets and resolves an ATTACK for each.
 * - "REVIVE": Revive a dead player. Receiver exits death state.
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class VitalDeltaBroadcastMessage {

    public static final String TYPE_DELTA = "DELTA";
    public static final String TYPE_ATTACK = "ATTACK";
    public static final String TYPE_AREA_ATTACK = "AREA_ATTACK";
    public static final String TYPE_ATTACK_RESULT = "ATTACK_RESULT";
    public static final String TYPE_PROXIMITY = "PROXIMITY";
    public static final String TYPE_REVIVE = "REVIVE";

    /** Target entity ID, e.g. "@user:char" (player) or "cow2" (NPC) */
    private String targetEntityId;

    /** Message type: "DELTA" (direct vital change) or "ATTACK" (receiver calculates damage) */
    @Builder.Default
    private String type = TYPE_DELTA;

    /** Vital type: "HEALTH", "MANA", "STAMINA" — used for DELTA messages */
    private String vitalType;

    /** Delta value to apply: negative = damage, positive = heal — used for DELTA messages */
    private double delta;

    /** Source entity ID that initiated this effect */
    private String sourceEntityId;

    /** World ID */
    private String worldId;

    // --- ATTACK fields (only used when type = "ATTACK") ---

    /** Raw damage by its type */
    @Singular("damage")
    private Map<DamageType, Double> damages;

    /** Physical hit chance (0-1) */
    private double physicalAccuracy;

    /** Magical hit chance (0-1) */
    private double magicalAccuracy;

    /** Critical hit chance (0-1) */
    private double critChance;

    /** Critical hit multiplier (e.g. 1.5) */
    private double critMultiplier;

    /** Source session ID (for looking up attacker position in Redis) */
    private String sourceSessionId;

    /** Weapon item ID used for the attack (for special weapon checks, e.g. silver, boss-only) */
    private String weaponItemId;

    /** Damage over time for the one who is hit, "damage:interval:duration:probability[:type]" */
    private String dot;

    /** Effects with a duration on the one who is hit, "stat:value:duration[:probability],…", e.g. a paralysis */
    private String hitEffects;

    /** Identifies the attack, an area attack has a result for each target and each strike */
    private String attackId;

    /** Position of the attacker, null if the distance does not matter */
    private Vector3 sourcePosition;

    /** Distances at which the weapon works, null if the distance does not matter */
    private WeaponRange weaponRange;

    // --- AREA_ATTACK fields, there is no targetEntityId ---

    /** Center of the attacked area */
    private Vector3 center;

    /** Radius of the attacked area in blocks */
    private double radius;

    /** Share of the damage that is lost from the center to the edge of the area (0-1) */
    private double areaFalloff;

    /** No roll for hit or evasion, only the defense counts. For areas that one can leave in time. */
    private boolean sureHit;

    // --- Sound fields (optional, used to relay positional sound via ATTACK_RESULT) ---

    /** Sound URL to play at the source entity's position (e.g. NPC hit sound) */
    private String soundUrl;

    /** Sound position X coordinate */
    private double soundX;

    /** Sound position Y coordinate */
    private double soundY;

    /** Sound position Z coordinate */
    private double soundZ;

    public double damageOf(DamageType type) {
        return damages == null ? 0 : damages.getOrDefault(type, 0.0);
    }

    /** Whether there is damage that is neither physical nor magical */
    public boolean hasElements() {
        return Stream.of(DamageType.values()).anyMatch(type -> type.isElement() && damageOf(type) > 0);
    }
}
