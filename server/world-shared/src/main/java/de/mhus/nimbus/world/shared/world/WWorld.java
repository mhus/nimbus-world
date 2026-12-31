package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.annotations.TypeScript;
import de.mhus.nimbus.shared.types.Identifiable;
import de.mhus.nimbus.shared.types.UserId;
import de.mhus.nimbus.shared.user.ActorRoles;
import de.mhus.nimbus.shared.user.WorldRoles;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Document(collection = "worlds")
// @GenerateTypeScript("entities") - need to clarify WEntryPoint type
public class WWorld implements Identifiable {

    @Id
    private String id; // MongoDB ObjectId als String oder UUID

    @Indexed(unique = true)
    private String worldId; // Externe World ID

    @Indexed
    private String regionId; // Zugehörige Region ID

    private String description;

    /**
     * Public data containing the generated WorldInfo DTO.
     * This is what gets serialized and sent to clients.
     */
    @TypeScript(type = "WorldInfo")
    private WorldInfo publicData; // eingebettete Struktur aus generated Modul

    private Instant createdAt;
    private Instant updatedAt;

    @Builder.Default
    private boolean enabled = true; // Standardmäßig aktiviert

    // Zugriff / Berechtigungen
    @Builder.Default
    private Set<String> owner = Set.of(); // liste von userIds

    @Builder.Default
    private Set<String> editor = Set.of(); // liste von userIds

    @Builder.Default
    private Set<String> supporter = Set.of(); // liste von userIds

    @Builder.Default
    private Set<String> player = Set.of(); // liste von userIds

    /** If true, any player can join this world (no player list check). */
    @Builder.Default
    private boolean publicFlag = false;

    /** If true, this world is synced to the universe for discovery. */
    @Builder.Default
    private boolean universeSync = false;

    /**
     * Instance type for this world.
     * Defines how instances are managed and who can join them.
     * NONE = no instances, PUBLIC = anyone can join, TEAM = team-based, PRIVATE = creator only.
     */
    @Builder.Default
    private WorldInstanceType instanceType = WorldInstanceType.NONE;

    /**
     * Maximum number of players allowed per instance.
     * Only relevant for PUBLIC and TEAM instance types.
     * 0 means unlimited.
     */
    @Builder.Default
    private int maxPlayersPerInstance = 0;

    /**
     * Default ground level for chunk generation (Y coordinate).
     * Used when no chunk data exists in database.
     */
    @Builder.Default
    private int groundLevel = 20;

    /**
     * Sea level for ocean/sea generation (Y coordinate).
     * If set, ocean blocks are generated up to this level.
     */
    @Builder.Default
    private Integer seaLevel = 50;

    /**
     * Block type ID for ground blocks (e.g., "r/grass" for grass).
     * Used when generating default chunks.
     */
    @Builder.Default
    private String groundBlockType = "n:g";

    /**
     * Block type ID for ocean blocks (e.g., "n:o").
     * Used when generating ocean in default chunks.
     */
    @Builder.Default
    private String seaBlockType = "n:o";

    /**
     * Seed for the world generator.
     * Used to initialize random generation of terrain and features.
     * Do not change after world creation to ensure consistent generation.
     */
    @Builder.Default
    private long noiseSeed = 1337; // Seed für Weltgenerator

    @Builder.Default
    private double noiseFrequency = 0.02; // Frequenz für Rauschfunktion

    /**
     * Name of the Gameplay service to use for this world. See GameplayService
     * and Gameplay implementations. If not set default gameplay is used.
     */
    private String gameplay; // Name des game handlings

    /**
     * Changes to the effects of the weather on players, null for the defaults. See WeatherEffectService.
     */
    private WeatherEffects weatherEffects;

    /**
     * History of era durations in minutes.
     * Each entry represents the duration of a completed era.
     * Index 0 = Era 1, Index 1 = Era 2, etc.
     * Updated when an era ends (incrementEra is called).
     */
    @Builder.Default
    private List<Long> eraHistory = List.of();

    /**
     * Epoch definitions for this world.
     * Each epoch extends the world with new content (layers, entities, items).
     * Epochs are numbered sequentially starting from 0.
     */
    @Builder.Default
    private List<WEpochMeta> epoches = List.of();

    public void touchForCreate() {
        Instant now = Instant.now();
        createdAt = now;
        touchForUpdate();
    }

    public void touchForUpdate() {
        updatedAt = Instant.now();
        if (publicData != null) publicData.setWorldId(getWorldId());
    }

    public int getChunkX(double worldX) {
        return getChunkX((int) Math.floor(worldX));
    }

    /**
     * Calculate chunk X coordinate from world X coordinate.
     * Uses configured chunkSize from WorldInfo.
     *
     * @param worldX World X coordinate
     * @return Chunk X coordinate
     */
    public int getChunkX(int worldX) {
        if (publicData == null) {
            throw new IllegalStateException("World has no publicData");
        }
        int chunkSize = publicData.getChunkSize();
        return Math.floorDiv(worldX, chunkSize);
    }

    public int getChunkZ(double worldZ) {
        return getChunkZ((int) Math.floor(worldZ));
    }

    /**
     * Calculate chunk Z coordinate from world Z coordinate.
     * Uses configured chunkSize from WorldInfo.
     *
     * @param worldZ World Z coordinate
     * @return Chunk Z coordinate
     */
    public int getChunkZ(int worldZ) {
        if (publicData == null) {
            throw new IllegalStateException("World has no publicData");
        }
        int chunkSize = publicData.getChunkSize();
        return Math.floorDiv(worldZ, chunkSize);
    }

    /**
     * Calculate chunk key from world coordinates.
     * Format: "{cx}:{cz}"
     *
     * @param worldX World X coordinate
     * @param worldZ World Z coordinate
     * @return Chunk key string
     */
    public String getChunkKey(double worldX, double worldZ) {
        return getChunkX(worldX) + ":" + getChunkZ(worldZ);
    }

    /**
     * Calculate chunk key from world coordinates.
     * Format: "{cx}:{cz}"
     *
     * @param worldX World X coordinate
     * @param worldZ World Z coordinate
     * @return Chunk key string
     */
    public String getChunkKey(int worldX, int worldZ) {
        return getChunkX(worldX) + ":" + getChunkZ(worldZ);
    }

    public boolean isPlayerAllowed(UserId userId) {
        if (publicFlag) return true;
        if (userId == null) return false;
        return player.contains(userId.getId()) || owner.contains(userId.getId());
    }

    public boolean isEditorAllowed(UserId userId) {
        if (userId == null) return false;
        return editor.contains(userId.getId()) || owner.contains(userId.getId());
    }

    public boolean isSupporterAllowed(UserId userId) {
        if (userId == null) return false;
        return supporter.contains(userId.getId()) || owner.contains(userId.getId());
    }

    public boolean isOwnerAllowed(UserId userId) {
        if (userId == null) return false;
        return owner.contains(userId.getId());
    }

    public List<WorldRoles> getRolesForUser(UserId userId) {
        if (userId == null) return List.of();
        if (isOwnerAllowed(userId))
            return List.of(WorldRoles.OWNER, WorldRoles.SUPPORT, WorldRoles.EDITOR, WorldRoles.PLAYER);
        if (isEditorAllowed(userId)) {
            if (isSupporterAllowed(userId)) return List.of(WorldRoles.SUPPORT, WorldRoles.EDITOR, WorldRoles.PLAYER);
            else return List.of(WorldRoles.EDITOR, WorldRoles.PLAYER);
        }
        if (isPlayerAllowed(userId)) return List.of(WorldRoles.PLAYER);
        return List.of();
    }

    public List<ActorRoles> getActorRolesForUser(UserId userId) {
        if (userId == null) return List.of();
        if (isOwnerAllowed(userId)) return List.of(ActorRoles.SUPPORT, ActorRoles.EDITOR, ActorRoles.PLAYER);
        if (isEditorAllowed(userId)) {
            if (isSupporterAllowed(userId)) return List.of(ActorRoles.SUPPORT, ActorRoles.EDITOR, ActorRoles.PLAYER);
            else return List.of(ActorRoles.EDITOR, ActorRoles.PLAYER);
        }
        if (isPlayerAllowed(userId)) return List.of(ActorRoles.PLAYER);
        return List.of();
    }
}
