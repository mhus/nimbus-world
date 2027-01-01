package de.mhus.nimbus.world.shared.access;

import de.mhus.nimbus.shared.security.Base64Service;
import de.mhus.nimbus.shared.security.JwtService;
import de.mhus.nimbus.shared.security.KeyIntent;
import de.mhus.nimbus.shared.security.KeyType;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.UserId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.user.ActorRoles;
import de.mhus.nimbus.shared.user.WorldRoles;
import de.mhus.nimbus.world.shared.dto.*;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.region.RegionSettings;
import de.mhus.nimbus.world.shared.session.WSession;
import de.mhus.nimbus.world.shared.session.WSessionStatus;
import de.mhus.nimbus.world.shared.team.WTeamService;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldService;
import de.mhus.nimbus.world.shared.world.WorldInstanceType;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for world access management and development authentication.
 *
 * Business Logic Layer:
 * - Provides world and character information
 * - Manages role-based access control
 * - Creates development login tokens (session and agent)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AccessService {

    private final WWorldService worldService;
    private final RCharacterService characterService;
    private final de.mhus.nimbus.world.shared.sector.RUserService userService;
    private final de.mhus.nimbus.world.shared.session.WSessionService sessionService;
    private final de.mhus.nimbus.world.shared.world.WWorldInstanceService worldInstanceService;
    private final WTeamService teamService;
    private final WHexGridService hexGridService;
    private final HexSettingsService hexSettingsService;
    private final JwtService jwtService;
    private final AccessSettings properties;
    private final Base64Service base64Service;
    private final de.mhus.nimbus.shared.utils.LocationService locationService;
    private final RegionSettings regionProperties;
    private final tools.jackson.databind.ObjectMapper objectMapper;

    @Autowired
    @Lazy
    private de.mhus.nimbus.world.shared.client.WorldClientService worldClientService;

    @Autowired
    @Lazy
    private de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService redisMessagingService;

    // Cache for world token (server-to-server authentication)
    private volatile String cachedWorldToken;
    private volatile Instant cachedWorldTokenExpiry;
    private final Object worldTokenLock = new Object();

    // ===== 1. getWorlds =====

    /**
     * Retrieves worlds from the system with optional search filter.
     * Uses database-level filtering and pagination.
     *
     * @param searchQuery Optional search term to filter world names (can be null/empty)
     * @param limit Maximum number of results to return (default 100)
     * @return List of WorldInfoDto with basic world information
     */
    @Transactional(readOnly = true)
    public List<WorldInfoDto> getWorlds(String searchQuery, int limit) {
        log.debug("Fetching worlds with search='{}', limit={}", searchQuery, limit);

        // Use database-level filtering and pagination
        var result = worldService.searchWorlds(searchQuery, 0, limit);

        // Filter to main worlds only (no zones, no instances)
        return result.worlds().stream()
                .filter(w -> WorldId.unchecked(w.getWorldId()).isMain())
                .map(this::mapToWorldInfoDto)
                .toList();
    }

    /**
     * Maps WWorld entity to WorldInfoDto.
     */
    private WorldInfoDto mapToWorldInfoDto(WWorld world) {
        return WorldInfoDto.builder()
                .worldId(world.getWorldId())
                .title(
                        world.getPublicData() == null
                                ? ""
                                : world.getPublicData().getTitle())
                .description(world.getDescription())
                .regionId(world.getRegionId())
                .enabled(world.isEnabled())
                .publicFlag(world.isPublicFlag())
                .epoches(world.getEpoches() != null ? world.getEpoches() : java.util.List.of())
                .build();
    }

    // ===== 1b. getZonesForWorld =====

    /**
     * Retrieves zones for a main world.
     *
     * @param worldId The main world's worldId
     * @return List of WorldInfoDto for zones
     */
    @Transactional(readOnly = true)
    public List<WorldInfoDto> getZonesForWorld(String worldId) {
        log.debug("Fetching zones for world: {}", worldId);
        return worldService.findZonesForMainWorld(worldId).stream()
                .map(this::mapToWorldInfoDto)
                .toList();
    }

    /**
     * Retrieves the hexes of a world or zone a session can start in.
     *
     * @param worldId The worldId of a main world or a zone
     * @return entry points by title, one for each epoch variant of a hex
     */
    @Transactional(readOnly = true)
    public List<HexEntryPoint> getHexEntryPoints(String worldId) {
        log.debug("Fetching hex entry points for world: {}", worldId);
        return hexGridService.findWithEntryPoint(worldId).stream()
                .map(this::mapToHexEntryPoint)
                .sorted(Comparator.comparing(HexEntryPoint::title))
                .toList();
    }

    private HexEntryPoint mapToHexEntryPoint(WHexGrid hex) {
        var position = hex.getPublicData().getPosition();
        return new HexEntryPoint(
                position.getQ(),
                position.getR(),
                hexSettingsService.findTitle(hex).orElseGet(hex::getPosition),
                hex.getEpoches() != null ? hex.getEpoches() : List.of());
    }

    // ===== 1c. getInstancesForPlayer =====

    /**
     * Retrieves instances accessible by a player in a specific world.
     * If allInstances is true, returns all instances (for SUPPORT actors).
     * Otherwise, access depends on the world's instanceType:
     * <ul>
     *   <li>All types: creator or in players list → access</li>
     *   <li>TEAM: additionally, player invited via a team for the instance → access</li>
     *   <li>PUBLIC: additionally, anyone can join if activePlayers &lt; maxPlayersPerInstance
     *       (creator/players bypass the limit)</li>
     * </ul>
     *
     * @param worldId The main world's worldId
     * @param playerId The playerId (used for filtering when allInstances=false)
     * @param allInstances If true, return all instances regardless of player access
     * @return List of matching instances
     */
    @Transactional(readOnly = true)
    public List<WWorldInstance> getInstancesForPlayer(String worldId, String playerId, boolean allInstances) {
        log.debug("Fetching instances for player={} in world={} (allInstances={})", playerId, worldId, allInstances);
        var all = worldInstanceService.findByWorldId(worldId);
        if (allInstances) {
            return all;
        }

        var world = worldService.getByWorldId(worldId).orElse(null);
        WorldInstanceType instanceType =
                world != null && world.getInstanceType() != null ? world.getInstanceType() : WorldInstanceType.PRIVATE;
        int maxPlayers = world != null ? world.getMaxPlayersPerInstance() : 0;

        return all.stream()
                .filter(instance -> isInstanceAccessible(instance, playerId, instanceType, maxPlayers))
                .toList();
    }

    /** Whether the player may play in the instance of the given world. */
    public boolean mayEnter(WWorldInstance instance, String playerId, WWorld world) {
        WorldInstanceType instanceType =
                world.getInstanceType() != null ? world.getInstanceType() : WorldInstanceType.PRIVATE;
        return isInstanceAccessible(instance, playerId, instanceType, world.getMaxPlayersPerInstance());
    }

    /**
     * Check if a player can access a specific instance based on the instance's own accessType
     * (if set) or the world's instance type as fallback.
     */
    private boolean isInstanceAccessible(
            WWorldInstance instance, String playerId, WorldInstanceType instanceType, int maxPlayers) {
        // Creator or in players list → always allowed
        if (instance.isPlayerAllowed(playerId)) {
            return true;
        }

        // Instance-level accessType overrides world-level instanceType
        if (instance.getAccessType() != null) {
            return switch (instance.getAccessType()) {
                case PRIVATE -> false;
                case TEAM -> teamService.isPlayerInvitedToTeam(instance.getWorldWithInstanceId(), playerId);
                case PUBLIC -> maxPlayers <= 0 || instance.getActivePlayerCount() < maxPlayers;
            };
        }

        return switch (instanceType) {
            case NONE, PRIVATE -> false;
            case TEAM -> teamService.isPlayerInvitedToTeam(instance.getWorldWithInstanceId(), playerId);
            case PUBLIC -> maxPlayers <= 0 || instance.getActivePlayerCount() < maxPlayers;
        };
    }

    // ===== 2. getUsers =====

    /**
     * Retrieves users from the system with optional search filter.
     * Always limits results to prevent overwhelming responses.
     *
     * @param searchQuery Optional search term to filter usernames (can be null/empty)
     * @param limit Maximum number of results to return (default 100)
     * @return List of UserInfoDto with basic user information
     */
    @Transactional(readOnly = true)
    public List<UserInfoDto> getUsers(String searchQuery, int limit) {
        log.debug("Fetching users with search='{}', limit={}", searchQuery, limit);

        List<de.mhus.nimbus.world.shared.sector.RUser> users = userService.listAll();

        // Filter by search query if provided (searches in username and email)
        if (searchQuery != null && !searchQuery.isBlank()) {
            String queryLower = searchQuery.toLowerCase(Locale.ROOT);
            users = users.stream()
                    .filter(u -> (u.getName() != null
                                    && u.getName().toLowerCase(Locale.ROOT).contains(queryLower))
                            || (u.getEmail() != null
                                    && u.getEmail().toLowerCase(Locale.ROOT).contains(queryLower)))
                    .collect(Collectors.toList());
        }

        // Always limit results (even without search)
        users = users.stream().limit(limit).collect(Collectors.toList());

        return users.stream().map(this::mapToUserInfoDto).collect(Collectors.toList());
    }

    /**
     * Maps RUser entity to UserInfoDto.
     */
    private UserInfoDto mapToUserInfoDto(de.mhus.nimbus.world.shared.sector.RUser user) {
        return UserInfoDto.builder()
                .id(user.getId())
                .username(user.getName())
                .email(user.getEmail())
                .enabled(user.isEnabled())
                .build();
    }

    // ===== 3. getCharactersForUserInWorld =====

    /**
     * Retrieves all characters for a user in a specific world.
     *
     * @param userId User ID to search for
     * @param worldId World ID to search in
     * @return List of CharacterInfoDto
     * @throws IllegalArgumentException if world not found
     */
    @Transactional(readOnly = true)
    public List<CharacterInfoDto> getCharactersForUserInWorld(String userId, String worldId) {
        log.debug("Fetching characters for user={} in world={}", userId, worldId);

        // Validate world exists and get regionId
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));

        String regionId = world.getRegionId();
        if (regionId == null || regionId.isBlank()) {
            throw new IllegalStateException("World has no regionId: " + worldId);
        }

        // Fetch characters for user in this region
        List<RCharacter> characters = characterService.listCharacters(userId, regionId);

        return characters.stream().map(this::mapToCharacterInfoDto).collect(Collectors.toList());
    }

    /**
     * Maps RCharacter entity to CharacterInfoDto.
     */
    private CharacterInfoDto mapToCharacterInfoDto(RCharacter character) {
        return CharacterInfoDto.builder()
                .id(character.getName())
                .name(character.getName())
                .display(character.getPublicData().getTitle())
                .userId(character.getUserId())
                .regionId(character.getRegionId())
                .build();
    }

    // ===== 3. getRolesForCharacterInWorld =====

    /**
     * Retrieves roles for a character in a specific world.
     *
     * @param characterId Character ID (RCharacter.id)
     * @param worldId World ID
     * @return WorldRoleDto with list of WorldRoles
     * @throws IllegalArgumentException if world or character not found
     */
    @Transactional(readOnly = true)
    public WorldRoleDto getRolesForCharacterInWorld(String characterId, String worldId) {
        log.debug("Fetching roles for character={} in world={}", characterId, worldId);

        // Get world
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));

        // Get character to extract userId
        RCharacter character = characterService.listCharactersByRegion(world.getRegionId()).stream()
                .filter(c -> c.getId().equals(characterId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Character not found: " + characterId));

        // Get roles from world using userId
        UserId userId = UserId.of(character.getUserId())
                .orElseThrow(() -> new IllegalArgumentException("Invalid userId: " + character.getUserId()));

        List<WorldRoles> roles = world.getRolesForUser(userId);

        return WorldRoleDto.builder()
                .characterId(characterId)
                .worldId(worldId)
                .roles(roles)
                .build();
    }

    // ===== 4. devSessionLogin =====

    /**
     * Creates a session-based access token for development purposes.
     *
     * @param request DevSessionLoginRequest with worldId, userId, characterId, actor
     * @return DevLoginResponse with token, URLs, sessionId, and playerId
     * @throws IllegalArgumentException if validation fails
     */
    @Transactional
    public DevLoginResponse devSessionLogin(DevSessionLoginRequest request) {
        log.info(
                "Dev session login: user={}, world={}, character={}, actor={}",
                request.getUserId(),
                request.getWorldId(),
                request.getCharacterId(),
                request.getActor());

        WorldId worldId = WorldId.of(request.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + request.getWorldId()));

        // Validate world exists
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + request.getWorldId()));

        // Load main world for permission checks (zones/instances inherit permissions from main world)
        WorldId mainWorldId = worldId.toMainWorld();
        WWorld mainWorld = mainWorldId.getId().equals(worldId.getId())
                ? world
                : worldService
                        .getByWorldId(mainWorldId)
                        .orElseThrow(
                                () -> new IllegalArgumentException("Main world not found: " + mainWorldId.getId()));

        // Validate actor permissions against main world
        UserId loginUserId = UserId.of(request.getUserId())
                .orElseThrow(() -> new IllegalArgumentException("Invalid userId: " + request.getUserId()));

        validateActorPermission(request.getActor(), loginUserId, mainWorld);

        // Validate character exists
        RCharacter character = characterService
                .getCharacter(request.getUserId(), world.getRegionId(), request.getCharacterId())
                .orElseThrow(() -> new IllegalArgumentException("Character not found: " + request.getCharacterId()));

        // Validate userId matches
        if (!character.getUserId().equals(request.getUserId())) {
            throw new IllegalArgumentException("Character does not belong to user: " + request.getUserId());
        }

        PlayerId playerId = PlayerId.of(request.getUserId(), request.getCharacterId())
                .orElseThrow(() -> new IllegalArgumentException("Invalid userId or characterId"));

        // Close any existing session for this player to prevent multiple logins
        closePlayerSession(world.getRegionId(), playerId.getId());

        // Determine effective worldId (might include an instanceId)
        String effectiveWorldId = worldId.getId();

        // Remove player from all other instances of this world (player can only be in one instance)
        removePlayerFromAllInstances(mainWorldId.getId(), playerId.getId());

        // Handle instance selection based on actor
        if (request.getInstanceId() != null && !request.getInstanceId().isBlank()) {
            // Build full instance worldId if only the instance part was provided
            String fullInstanceId = request.getInstanceId();
            if (!fullInstanceId.contains(":")) {
                fullInstanceId = WorldId.worldWithInstance(worldId.getId(), fullInstanceId);
            }
            // Explicit instance selected (PLAYER rejoin or SUPPORT join)
            final String resolvedInstanceId = fullInstanceId;
            var existingInstance = worldInstanceService
                    .findByInstanceIdWithValidation(resolvedInstanceId)
                    .orElseThrow(() -> new IllegalArgumentException("Instance not found: " + resolvedInstanceId));

            // PLAYER: must pass instance access check; SUPPORT: can join any instance
            if (request.getActor() == ActorRoles.PLAYER) {
                if (!mayEnter(existingInstance, playerId.getId(), world)) {
                    throw new IllegalArgumentException("Player not allowed in instance: " + request.getInstanceId());
                }
            }

            worldInstanceService.addActivePlayerAtomic(existingInstance.getInstanceId(), playerId.getId());
            effectiveWorldId = existingInstance.addressIn(worldId).getId();
            log.info(
                    "{} joining instance: instanceId={}, playerId={}",
                    request.getActor(),
                    existingInstance.getInstanceId(),
                    playerId.getId());

        } else if (request.getActor() == ActorRoles.PLAYER) {
            // PLAYER without instanceId: auto-create new instance
            WWorldInstance instance = worldInstanceService.createInstanceForPlayer(
                    worldId.getId(),
                    world.getPublicData().getTitle(),
                    playerId.getId(),
                    character.getPublicData().getTitle());
            effectiveWorldId = instance.addressIn(worldId).getId();
            log.info(
                    "Auto-created world instance for player: instanceId={}, worldId={}, playerId={}",
                    instance.getInstanceId(),
                    worldId.getId(),
                    playerId.getId());
        }

        // Notify world-life and other services about the active world
        notifyWorldActive(effectiveWorldId);

        // Create session with effective worldId (original worldId or instanceId)
        WorldId sessionWorldId = WorldId.unchecked(effectiveWorldId);
        WSession session = sessionService.create(sessionWorldId, playerId, String.valueOf(request.getActor()));

        // Set entry point if provided
        if (request.getEntryPoint() != null && !request.getEntryPoint().isBlank()) {
            sessionService.updateEntryPoint(session.getId(), request.getEntryPoint());
            log.debug(
                    "Entry point set for session: sessionId={}, entryPoint={}",
                    session.getId(),
                    request.getEntryPoint());
        }

        // Create JWT token
        String token = createSessionToken(
                world.getRegionId(),
                playerId.getUserId(),
                effectiveWorldId,
                playerId.getCharacterId(),
                request.getActor().name(),
                session.getId());

        // Build response with configured URLs
        return DevLoginResponse.builder()
                .accessToken(token)
                .accessUrls(properties.getAccessUrls())
                .jumpUrl(findJumpUrl(properties, request, session.getId(), effectiveWorldId))
                .sessionId(session.getId())
                .playerId(playerId.getId())
                .build();
    }

    /**
     * Notify all services (e.g. world-life) that a world is active.
     * Published on global Redis channel so world-life can dynamically subscribe.
     */
    public void notifyWorldActive(String worldId) {
        try {
            redisMessagingService.publishGlobal("active", worldId);
            log.debug("Published world active notification: {}", worldId);
        } catch (Exception e) {
            log.warn("Failed to publish world active notification: {}", e.getMessage());
        }
    }

    /**
     * Remove a player from all instances of the given world.
     * Ensures a player is only active in one instance at a time.
     */
    private void removePlayerFromAllInstances(String worldId, String playerId) {
        var instances = worldInstanceService.findByWorldId(worldId);
        for (var instance : instances) {
            if (instance.getActivePlayers() != null
                    && instance.getActivePlayers().contains(playerId)) {
                worldInstanceService.removeActivePlayerAtomic(instance.getInstanceId(), playerId);
                log.info("Removed player {} from instance {} (switching instance)", playerId, instance.getInstanceId());
            }
        }
    }

    private String findJumpUrl(
            AccessSettings properties, DevSessionLoginRequest request, String sessionId, String effectiveWorldId) {
        var url =
                request.getActor() == ActorRoles.EDITOR ? properties.getJumpUrlEditor() : properties.getJumpUrlViewer();
        url = url.replace("{worldId}", effectiveWorldId);
        url = url.replace("{session}", sessionId);
        url = url.replace("{userId}", request.getUserId());
        url = url.replace("{characterId}", request.getCharacterId());
        return url;
    }

    /**
     * Validates that the user has the required permissions for the requested actor role.
     * Always checks against the main world (not zone/instance).
     *
     * @param actor The requested actor role
     * @param userId The user attempting to login
     * @param mainWorld The main world to check permissions against
     * @throws IllegalArgumentException if the user does not have the required permissions
     */
    private void validateActorPermission(ActorRoles actor, UserId userId, WWorld mainWorld) {
        switch (actor) {
            case PLAYER:
                if (!mainWorld.isPlayerAllowed(userId)) {
                    throw new IllegalArgumentException(
                            "User " + userId.getId() + " is not allowed as PLAYER in world " + mainWorld.getWorldId());
                }
                break;
            case EDITOR:
                if (!mainWorld.isEditorAllowed(userId) && !mainWorld.isOwnerAllowed(userId)) {
                    throw new IllegalArgumentException(
                            "User " + userId.getId() + " is not allowed as EDITOR in world " + mainWorld.getWorldId());
                }
                break;
            case SUPPORT:
                if (!mainWorld.isSupporterAllowed(userId) && !mainWorld.isOwnerAllowed(userId)) {
                    throw new IllegalArgumentException(
                            "User " + userId.getId() + " is not allowed as SUPPORT in world " + mainWorld.getWorldId());
                }
                break;
            default:
                throw new IllegalArgumentException("Unknown actor role: " + actor);
        }
        log.debug(
                "Actor permission validated: user={}, actor={}, world={}",
                userId.getId(),
                actor,
                mainWorld.getWorldId());
    }

    private String findJumpUrl(AccessSettings properties, DevAgentLoginRequest request) {
        var url = properties.getJumpUrlAgent();
        url = url.replace("{worldId}", request.getWorldId());
        url = url.replace("{userId}", request.getUserId());
        return url;
    }

    /**
     * Creates a JWT token for session-based access (used by teleportation).
     *
     * @param regionId Region ID
     * @param userId User ID
     * @param worldId World ID (can include instance)
     * @param characterId Character ID
     * @param role Actor role
     * @param sessionId Session ID
     * @return JWT token
     */
    public String createSessionTokenForTeleport(
            String regionId, String userId, String worldId, String characterId, String role, String sessionId) {
        return createSessionToken(regionId, userId, worldId, characterId, role, sessionId);
    }

    /**
     * Creates a JWT token for session-based access.
     */
    private String createSessionToken(
            String regionId, String userId, String worldId, String characterId, String role, String sessionId) {
        // Build claims map
        Map<String, Object> claims = new HashMap<>();
        claims.put("agent", false);
        claims.put("worldId", worldId);
        claims.put("userId", userId);
        claims.put("characterId", characterId);
        claims.put("role", role);
        claims.put("sessionId", sessionId);
        claims.put("regionId", regionId);

        // Calculate expiration (use sessionTokenTtlSeconds for session tokens)
        Instant expiresAt = Instant.now().plusSeconds(properties.getSessionTokenTtlSeconds());

        // Create token using JwtService
        return jwtService.createTokenWithPrivateKey(
                KeyType.SECTOR,
                KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN),
                userId,
                claims,
                expiresAt);
    }

    // ===== 5. devAgentLogin =====

    /**
     * Creates an agent access token for development purposes.
     * Agent tokens are not bound to a session or character.
     *
     * @param request DevAgentLoginRequest with worldId and userId
     * @return DevLoginResponse with token and URLs (no sessionId/playerId)
     * @throws IllegalArgumentException if validation fails
     */
    @Transactional(readOnly = true)
    public DevLoginResponse devAgentLogin(DevAgentLoginRequest request) {
        log.info("Dev agent login: user={}, world={}", request.getUserId(), request.getWorldId());

        // Validate world exists
        WWorld world = worldService
                .getByWorldId(request.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + request.getWorldId()));

        // Create JWT token
        String token = createAgentToken(world.getRegionId(), request.getUserId(), request.getWorldId());

        // Build response with configured URLs (no sessionId/playerId)
        return DevLoginResponse.builder()
                .accessToken(token)
                .accessUrls(properties.getAccessUrls())
                .jumpUrl(findJumpUrl(properties, request))
                .sessionId(null)
                .playerId(null)
                .build();
    }

    /**
     * Creates a JWT token for agent access.
     */
    private String createAgentToken(String regionId, String userId, String worldId) {
        // Build claims map (agent mode - no characterId, role, or sessionId)
        Map<String, Object> claims = new HashMap<>();
        claims.put("agent", true);
        claims.put("worldId", worldId);
        claims.put("userId", userId);
        claims.put("regionId", regionId);

        // Calculate expiration (use agentTokenTtlSeconds for agent tokens)
        Instant expiresAt = Instant.now().plusSeconds(properties.getAgentTokenTtlSeconds());

        // Create token using JwtService
        return jwtService.createTokenWithPrivateKey(
                KeyType.SECTOR,
                KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN),
                userId,
                claims,
                expiresAt);
    }

    // ===== 6. authorizeWithToken =====

    /**
     * Internal record for parsed access token claims.
     */
    private record AccessTokenClaims(
            boolean agent,
            String worldId,
            String userId,
            String characterId, // null for agent
            String role, // null for agent
            String sessionId, // null for agent
            String regionId) {}

    /**
     * Validates access token and creates session cookies.
     *
     * @param accessToken The access token from /devlogin
     * @param response HttpServletResponse for cookie manipulation
     * @throws IllegalArgumentException if token invalid or world not found
     * @throws IllegalStateException if session invalid or access denied
     */
    @Transactional
    public void authorizeWithToken(String accessToken, HttpServletResponse response) {
        log.debug("Authorizing with access token");

        // 1. Validate and parse access token
        AccessTokenClaims claims = validateAndParseAccessToken(accessToken);

        // 2. Get world
        WWorld world = worldService
                .getByWorldId(claims.worldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + claims.worldId()));

        // 3. Validate based on agent flag
        if (claims.agent()) {
            validateAgentAccess(claims.userId(), world);
        } else {
            validateSessionAccess(claims, world);
        }

        // 4. Create session token
        SessionTokenWithExpiry tokenWithExpiry = createSessionTokenFromAccess(claims, claims.regionId());

        // 5. Set cookies
        setCookies(response, tokenWithExpiry.token(), tokenWithExpiry.expiresAt(), claims);

        log.info(
                "Authorization successful - worldId={}, userId={}, agent={}",
                claims.worldId(),
                claims.userId(),
                claims.agent());
    }

    /**
     * Validates access token and extracts claims.
     */
    private AccessTokenClaims validateAndParseAccessToken(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Access token is required");
        }

        // Validate token signature. The signing key is selected via the sector server id,
        // so the regionId claim is not needed for validation and is read from the
        // validated claims below (no manual parsing of the unsigned payload).
        Optional<Jws<Claims>> jwsOpt = jwtService.validateTokenWithPublicKey(
                token,
                KeyType.SECTOR,
                KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN));

        if (jwsOpt.isEmpty()) {
            throw new IllegalArgumentException("Invalid or expired access token");
        }

        Claims claims = jwsOpt.get().getPayload();

        // Extract claims
        Boolean agent = claims.get("agent", Boolean.class);
        String worldId = claims.get("worldId", String.class);
        String userId = claims.get("userId", String.class);
        String characterId = claims.get("characterId", String.class);
        String role = claims.get("role", String.class);
        String sessionId = claims.get("sessionId", String.class);
        String regionId = claims.get("regionId", String.class);

        // Validate required fields
        if (agent == null || worldId == null || userId == null) {
            throw new IllegalArgumentException("Access token missing required claims");
        }
        if (regionId == null || regionId.isBlank()) {
            throw new IllegalArgumentException("Token missing regionId claim");
        }

        // Session tokens require additional fields
        if (!agent && (characterId == null || role == null || sessionId == null)) {
            throw new IllegalArgumentException("Session access token missing required claims");
        }

        return new AccessTokenClaims(agent, worldId, userId, characterId, role, sessionId, regionId);
    }

    /**
     * Validates session access by checking Redis session.
     */
    private void validateSessionAccess(AccessTokenClaims claims, WWorld world) {
        log.debug("Validating session access - sessionId={}", claims.sessionId());

        // Get session from Redis
        WSession session = sessionService
                .get(claims.sessionId())
                .orElseThrow(() -> new IllegalStateException("Session not found: " + claims.sessionId()));

        // Check status = WAITING
        if (session.getStatus() != WSessionStatus.WAITING) {
            throw new IllegalStateException("Session must be WAITING, found: " + session.getStatus());
        }

        // Check worldId matches
        if (!claims.worldId().equals(session.getWorldId())) {
            throw new IllegalStateException("Session worldId mismatch");
        }

        // Check playerId matches
        String expectedPlayerId = "@" + claims.userId() + ":" + claims.characterId();
        if (!expectedPlayerId.equals(session.getPlayerId())) {
            throw new IllegalStateException("Session playerId mismatch");
        }

        log.debug("Session validated and activated - sessionId={}", claims.sessionId());
    }

    /**
     * Validates agent access by checking user permissions in world.
     */
    private void validateAgentAccess(String userId, WWorld world) {
        log.debug("Validating agent access - userId={}, worldId={}", userId, world.getWorldId());

        UserId userIdObj =
                UserId.of(userId).orElseThrow(() -> new IllegalArgumentException("Invalid userId: " + userId));

        var userOpt = userService.getByUsername(userId);
        if (userOpt.isEmpty()) {
            throw new IllegalArgumentException("User not found: " + userId);
        }
        var user = userOpt.get();
        var worldIdOpt = WorldId.of(world.getWorldId());
        if (worldIdOpt.isEmpty()) {
            throw new IllegalArgumentException("Invalid worldId: " + world.getWorldId());
        }

        boolean hasAccess = user.isSectorAdmin()
                || user.isRegionAdmin(worldIdOpt.get())
                || world.isOwnerAllowed(userIdObj)
                || world.isEditorAllowed(userIdObj)
                || world.isSupporterAllowed(userIdObj);

        if (!hasAccess) {
            throw new IllegalStateException("User not authorized for agent access to world: " + world.getWorldId());
        }

        log.debug("Agent access validated - userId={}", userId);
    }

    /**
     * Creates session token from validated access token claims.
     */
    private record SessionTokenWithExpiry(String token, Instant expiresAt) {}

    private SessionTokenWithExpiry createSessionTokenFromAccess(AccessTokenClaims claims, String regionId) {
        Map<String, Object> tokenClaims = new HashMap<>();
        tokenClaims.put("agent", claims.agent());
        tokenClaims.put("worldId", claims.worldId());
        tokenClaims.put("userId", claims.userId());
        tokenClaims.put("regionId", regionId);

        if (!claims.agent()) {
            tokenClaims.put("characterId", claims.characterId());
            tokenClaims.put("role", claims.role());
            tokenClaims.put("sessionId", claims.sessionId());
        }

        // TTL: 24h (session) or 1h (agent)
        long ttlSeconds =
                claims.agent() ? properties.getAgentTokenTtlSeconds() : properties.getSessionTokenTtlSeconds();

        Instant expiresAt = Instant.now().plusSeconds(ttlSeconds);

        String token = jwtService.createTokenWithPrivateKey(
                KeyType.SECTOR,
                KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN),
                claims.userId(),
                tokenClaims,
                expiresAt);

        return new SessionTokenWithExpiry(token, expiresAt);
    }

    /**
     * Sets two cookies: sessionToken (httpOnly) and sessionData (JS-accessible).
     */
    private void setCookies(
            HttpServletResponse response, String sessionToken, Instant expiresAt, AccessTokenClaims claims) {
        // Calculate maxAge from the difference between expiration and now (in UTC)
        long maxAgeSeconds = expiresAt.getEpochSecond() - Instant.now().getEpochSecond();

        boolean secure = properties.isSecureCookies();
        String domain = properties.getCookieDomain();

        // Build Set-Cookie headers manually to include SameSite attribute
        String tokenCookieHeader =
                buildCookieHeader("sessionToken", sessionToken, secure, domain, (int) maxAgeSeconds, true);
        response.addHeader("Set-Cookie", tokenCookieHeader);

        // Cookie 2: sessionData (JS-accessible, Base64-encoded)
        String sessionData = buildSessionDataJson(claims);
        String encodedSessionData = base64Service.encode(sessionData);
        String dataCookieHeader =
                buildCookieHeader("sessionData", encodedSessionData, secure, domain, (int) maxAgeSeconds, false);
        response.addHeader("Set-Cookie", dataCookieHeader);

        log.info(
                "Cookies set - sessionToken (httpOnly, secure={}, domain='{}', path='/', maxAge={}, expiresAt={}), sessionData (JS-accessible, Base64-encoded, same settings)",
                secure,
                domain != null ? domain : "(none)",
                maxAgeSeconds,
                expiresAt);
    }

    /**
     * Builds Set-Cookie header with SameSite attribute.
     */
    private String buildCookieHeader(
            String name, String value, boolean secure, String domain, int maxAge, boolean httpOnly) {
        StringBuilder cookie = new StringBuilder();
        cookie.append(name).append("=").append(value);
        cookie.append("; Path=/");
        cookie.append("; Max-Age=").append(maxAge);

        if (domain != null && !domain.isBlank()) {
            cookie.append("; Domain=").append(domain);
        }

        if (secure) {
            cookie.append("; Secure");
        }

        if (httpOnly) {
            cookie.append("; HttpOnly");
        }

        // SameSite=None allows cross-site cookies (required for CORS), but needs Secure=true
        // For development without HTTPS, use SameSite=Lax
        if (secure) {
            cookie.append("; SameSite=None");
        } else {
            cookie.append("; SameSite=Lax");
        }

        return cookie.toString();
    }

    /**
     * Builds JSON string for sessionData cookie using a typed DTO and Jackson
     * (proper escaping instead of manual string concatenation).
     */
    private String buildSessionDataJson(AccessTokenClaims claims) {
        SessionDataDto dto = claims.agent()
                ? new SessionDataDto(claims.worldId(), claims.userId(), true, null, null, null)
                : new SessionDataDto(
                        claims.worldId(),
                        claims.userId(),
                        false,
                        claims.sessionId(),
                        claims.characterId(),
                        claims.role());
        try {
            return objectMapper.writeValueAsString(dto);
        } catch (tools.jackson.core.JacksonException e) {
            throw new IllegalStateException("Failed to serialize sessionData", e);
        }
    }

    /**
     * Typed payload for the sessionData cookie. Non-agent-only fields are omitted
     * when null (agent tokens) via {@code NON_NULL}.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private record SessionDataDto(
            String worldId, String userId, boolean agent, String sessionId, String characterId, String role) {}

    // ===== 7. getSessionStatus =====

    /**
     * Gets current authentication status from sessionToken cookie or Bearer token.
     * Returns user info, URLs for logout, and login URL.
     *
     * Supports three authentication types:
     * 1. Session tokens (agent=false) - via cookie
     * 2. Agent tokens (agent=true) - via cookie
     * 3. World tokens (serverToServer=true) - via Authorization Bearer header
     *
     * For agent tokens, characterId, role, and sessionId will be null.
     * For world tokens, all user-specific fields will be null.
     *
     * @param request HttpServletRequest containing sessionToken cookie or Bearer token
     * @return SessionStatusResponse with authentication info and URLs
     * @throws IllegalArgumentException if not authenticated or token invalid
     */
    public SessionStatusResponse getSessionStatus(HttpServletRequest request) {
        // First check for Bearer token (server-to-server)
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String bearerToken = authHeader.substring(7);
            return getStatusFromBearerToken(bearerToken);
        }

        // Otherwise check for cookie-based token
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            throw new IllegalArgumentException("No cookies or Authorization header found");
        }

        String sessionToken = null;
        for (Cookie cookie : cookies) {
            if ("sessionToken".equals(cookie.getName())) {
                sessionToken = cookie.getValue();
                break;
            }
        }

        if (sessionToken == null) {
            throw new IllegalArgumentException("Session token not found in cookies");
        }

        // Parse and validate token
        try {
            // Validate token with JWT service
            var jwsOpt = jwtService.validateTokenWithPublicKey(
                    sessionToken,
                    KeyType.SECTOR,
                    KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN));

            if (jwsOpt.isEmpty()) {
                throw new IllegalArgumentException("Token validation failed");
            }

            Claims claims = jwsOpt.get().getPayload();

            // Extract claims
            Boolean agent = claims.get("agent", Boolean.class);
            String worldId = claims.get("worldId", String.class);
            String userId = claims.get("userId", String.class);
            String characterId = claims.get("characterId", String.class);
            String actor = claims.get("role", String.class); // "role" field contains actor
            String sessionId = claims.get("sessionId", String.class);

            // Load roles dynamically
            List<String> roles = loadUserRoles(userId, worldId);

            // Build logout URLs
            List<String> accessUrls = properties.getAccessUrls();

            String logoutUrl = properties.getLogoutUrl();

            return SessionStatusResponse.builder()
                    .authenticated(true)
                    .agent(agent != null && agent)
                    .worldId(worldId)
                    .userId(userId)
                    .characterId(characterId)
                    .actor(actor)
                    .roles(roles)
                    .sessionId(sessionId)
                    .accessUrls(accessUrls)
                    .loginUrl(properties.getLoginUrl())
                    .logoutUrl(logoutUrl)
                    .build();

        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to parse session token: " + e.getMessage(), e);
        }
    }

    /**
     * Returns a minimal unauthenticated status response with loginUrl and logoutUrl.
     * Used when no valid session exists so clients can discover the configured login page.
     */
    public SessionStatusResponse getUnauthenticatedStatus() {
        return SessionStatusResponse.builder()
                .authenticated(false)
                .agent(false)
                .roles(List.of())
                .accessUrls(List.of())
                .loginUrl(properties.getLoginUrl())
                .logoutUrl(properties.getLogoutUrl())
                .build();
    }

    /**
     * Gets status from Bearer token (server-to-server authentication).
     */
    private SessionStatusResponse getStatusFromBearerToken(String bearerToken) {
        try {
            // Validate token with JWT service
            var jwsOpt = jwtService.validateTokenWithPublicKey(
                    bearerToken,
                    KeyType.SECTOR,
                    KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN));

            if (jwsOpt.isEmpty()) {
                throw new IllegalArgumentException("Bearer token validation failed");
            }

            Claims claims = jwsOpt.get().getPayload();

            // Check if this is a server-to-server token
            Boolean serverToServer = claims.get("serverToServer", Boolean.class);
            String serviceName = claims.get("serviceName", String.class);

            if (serverToServer == null || !serverToServer) {
                throw new IllegalArgumentException("Not a server-to-server token");
            }

            // Return status for server-to-server token
            // Note: No logout URLs for server tokens (they don't use cookies)
            return SessionStatusResponse.builder()
                    .authenticated(true)
                    .agent(false) // Not really agent, but serverToServer
                    .worldId(null)
                    .userId("service:" + serviceName)
                    .characterId(null)
                    .actor(null)
                    .roles(List.of("SERVER_TO_SERVER"))
                    .sessionId(null)
                    .accessUrls(List.of()) // No logout URLs for server tokens
                    .loginUrl(properties.getLoginUrl())
                    .logoutUrl(properties.getLogoutUrl())
                    .build();

        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to validate bearer token: " + e.getMessage(), e);
        }
    }

    /**
     * Loads user roles from RUserService and WWorldService.
     * Combines sector roles and world-specific roles.
     */
    private List<String> loadUserRoles(String userId, String worldId) {
        List<String> allRoles = new java.util.ArrayList<>();

        try {
            // Get sector roles from RUserService
            var sectorRoles = userService.getRoles(userId);
            sectorRoles.forEach(role -> allRoles.add("SECTOR_" + role.name()));
        } catch (Exception e) {
            log.warn("Failed to load sector roles for user={}: {}", userId, e.getMessage());
        }

        try {
            // Get world roles from WWorldService
            if (worldId != null && !worldId.isBlank()) {
                var worldOpt = worldService.getByWorldId(worldId);
                if (worldOpt.isPresent()) {
                    var world = worldOpt.get();
                    var userIdOpt = UserId.of(userId);
                    if (userIdOpt.isPresent()) {
                        var worldRoles = world.getRolesForUser(userIdOpt.get());
                        worldRoles.forEach(role -> allRoles.add("WORLD_" + role.name()));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to load world roles for user={}, world={}: {}", userId, worldId, e.getMessage());
        }

        return allRoles;
    }

    // ===== 8. logout =====

    /**
     * Logout by clearing session cookies.
     * Sets Max-Age=0 on sessionToken and sessionData cookies.
     *
     * @param response HttpServletResponse for cookie clearing
     */
    public void logout(jakarta.servlet.http.HttpServletResponse response) {
        // Clear sessionToken cookie
        jakarta.servlet.http.Cookie tokenCookie = new jakarta.servlet.http.Cookie("sessionToken", "");
        tokenCookie.setHttpOnly(true);
        tokenCookie.setSecure(properties.isSecureCookies());
        tokenCookie.setPath("/");
        tokenCookie.setMaxAge(0); // Delete cookie
        if (properties.getCookieDomain() != null
                && !properties.getCookieDomain().isBlank()) {
            tokenCookie.setDomain(properties.getCookieDomain());
        }
        response.addCookie(tokenCookie);

        // Clear sessionData cookie
        jakarta.servlet.http.Cookie dataCookie = new jakarta.servlet.http.Cookie("sessionData", "");
        dataCookie.setHttpOnly(false);
        dataCookie.setSecure(properties.isSecureCookies());
        dataCookie.setPath("/");
        dataCookie.setMaxAge(0); // Delete cookie
        if (properties.getCookieDomain() != null
                && !properties.getCookieDomain().isBlank()) {
            dataCookie.setDomain(properties.getCookieDomain());
        }
        response.addCookie(dataCookie);

        log.info("Session cookies cleared");
    }

    // ===== 9. getWorldToken (Server-to-Server) =====

    /**
     * Gets a world token for server-to-server authentication.
     * Token is cached and automatically renewed when expired.
     *
     * World tokens are different from user tokens:
     * - No worldId, userId, characterId
     * - Contains serviceName (from LocationService.applicationServiceName)
     * - Full access rights for inter-service communication
     * - TTL: 1 hour (agentTokenTtlSeconds)
     *
     * @return Bearer token for Authorization header
     */
    public String getWorldToken() {
        // Check if cached token is still valid
        if (cachedWorldToken != null && cachedWorldTokenExpiry != null) {
            // Renew if less than 5 minutes remaining
            if (Instant.now().plusSeconds(300).isBefore(cachedWorldTokenExpiry)) {
                log.debug("Using cached world token");
                return cachedWorldToken;
            }
        }

        // Generate new token (thread-safe)
        synchronized (worldTokenLock) {
            // Double-check after acquiring lock
            if (cachedWorldToken != null && cachedWorldTokenExpiry != null) {
                if (Instant.now().plusSeconds(300).isBefore(cachedWorldTokenExpiry)) {
                    return cachedWorldToken;
                }
            }

            // Get service name from LocationService
            String serviceName = locationService.getApplicationServiceName();

            log.info("Generating new world token for service: {}", serviceName);
            if (serviceName == null || serviceName.isBlank()) {
                throw new IllegalStateException("Service name not configured (spring.application.name)");
            }

            // Build claims for world token
            Map<String, Object> claims = new HashMap<>();
            claims.put("serviceName", serviceName);
            claims.put("serverToServer", true);

            // Calculate expiration (1 hour)
            Instant expiresAt = Instant.now().plusSeconds(properties.getAgentTokenTtlSeconds());

            // Create token
            var intent = KeyIntent.of(regionProperties.getSectorServerId(), KeyIntent.SECTOR_SERVER_JWT_TOKEN);
            String token = jwtService.createTokenWithPrivateKey(
                    KeyType.SECTOR, intent, "service:" + serviceName, claims, expiresAt);

            // Cache token
            cachedWorldToken = token;
            cachedWorldTokenExpiry = expiresAt;

            log.info("World token generated - serviceName={}, expiresAt={}", serviceName, expiresAt);

            return token;
        }
    }

    // ===== 10. closePlayerSession / destroyPlayerSession =====

    /**
     * Closes any existing session for a player gracefully.
     * Used during login to prevent multiple simultaneous logins.
     *
     * Steps:
     * 1. Check if player has an existing session in Redis (region:<regionId>:player:<playerId>)
     * 2. If exists, send closeSession command to player pod
     * 3. Wait with timeout (1s intervals) for Redis entry to be deleted
     * 4. If timeout, call destroyPlayerSession to force-close
     *
     * @param regionId Region ID
     * @param playerId Player ID
     */
    public void closePlayerSession(String regionId, String playerId) {
        log.debug("Attempting to close existing player session: regionId={}, playerId={}", regionId, playerId);

        // Check if player has an existing session
        Optional<String> existingSessionIdOpt = sessionService.getPlayerSessionId(regionId, playerId);
        if (existingSessionIdOpt.isEmpty()) {
            log.debug("No existing session found for player: regionId={}, playerId={}", regionId, playerId);
            return;
        }

        String existingSessionId = existingSessionIdOpt.get();
        log.info(
                "Found existing session for player, closing: regionId={}, playerId={}, sessionId={}",
                regionId,
                playerId,
                existingSessionId);

        // Get WSession to find playerUrl
        Optional<de.mhus.nimbus.world.shared.session.WSession> wSessionOpt =
                sessionService.getWithPlayerUrl(existingSessionId);
        if (wSessionOpt.isEmpty()) {
            log.warn(
                    "WSession not found for existing session, cannot send close command: sessionId={}",
                    existingSessionId);
            // Force destroy since we can't reach the player pod
            destroyPlayerSession(regionId, playerId, existingSessionId);
            return;
        }

        String playerUrl = wSessionOpt.get().getPlayerUrl();
        if (playerUrl == null || playerUrl.isBlank()) {
            log.warn(
                    "PlayerUrl not set for existing session, cannot send close command: sessionId={}",
                    existingSessionId);
            // Force destroy since we can't reach the player pod
            destroyPlayerSession(regionId, playerId, existingSessionId);
            return;
        }

        // Send closeSession command to player pod
        try {
            de.mhus.nimbus.world.shared.commands.CommandContext context =
                    de.mhus.nimbus.world.shared.commands.CommandContext.builder()
                            .worldId(wSessionOpt.get().getWorldId())
                            .sessionId(existingSessionId)
                            .build();

            worldClientService
                    .sendPlayerCommand(
                            wSessionOpt.get().getWorldId(),
                            existingSessionId,
                            playerUrl,
                            "session.close",
                            List.of(),
                            context)
                    .get(5, java.util.concurrent.TimeUnit.SECONDS); // 5s timeout for command execution

            log.debug(
                    "Sent closeSession command to player pod: sessionId={}, playerUrl={}",
                    existingSessionId,
                    playerUrl);

        } catch (Exception e) {
            log.error(
                    "Failed to send closeSession command: sessionId={}, playerUrl={}", existingSessionId, playerUrl, e);
            // Continue with polling - command might have partially succeeded
        }

        // Wait for Redis entry to be deleted (poll with timeout)
        int timeoutSeconds = properties.getCloseSessionTimeoutSeconds();
        long startTime = System.currentTimeMillis();
        boolean deleted = false;

        while ((System.currentTimeMillis() - startTime) < (timeoutSeconds * 1000L)) {
            // Check if Redis entry is gone
            if (sessionService.getPlayerSessionId(regionId, playerId).isEmpty()) {
                deleted = true;
                log.info(
                        "Player session closed successfully: regionId={}, playerId={}, sessionId={}",
                        regionId,
                        playerId,
                        existingSessionId);
                break;
            }

            // Wait 1 second before next check
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while waiting for session close: regionId={}, playerId={}", regionId, playerId);
                break;
            }
        }

        // If timeout, force destroy
        if (!deleted) {
            log.warn(
                    "Timeout waiting for session to close gracefully, forcing destroy: regionId={}, playerId={}, sessionId={}",
                    regionId,
                    playerId,
                    existingSessionId);
            destroyPlayerSession(regionId, playerId, existingSessionId);
        }
    }

    /**
     * Force-closes a player session by directly updating Redis.
     * Used when graceful close fails or times out.
     *
     * Steps:
     * 1. Update WSession status to CLOSED (this triggers Redis player entry deletion)
     * 2. Verify Redis entry is deleted
     *
     * @param regionId Region ID
     * @param playerId Player ID
     * @param sessionId Session ID
     */
    private void destroyPlayerSession(String regionId, String playerId, String sessionId) {
        log.warn(
                "Force-destroying player session: regionId={}, playerId={}, sessionId={}",
                regionId,
                playerId,
                sessionId);

        try {
            // Update WSession status to CLOSED (this also deletes player session entry)
            sessionService.updateStatus(sessionId, de.mhus.nimbus.world.shared.session.WSessionStatus.CLOSED);
            log.info("Force-closed session: sessionId={}", sessionId);

            // Verify Redis entry is deleted
            if (sessionService.getPlayerSessionId(regionId, playerId).isPresent()) {
                log.error(
                        "Failed to delete player session entry after force-close: regionId={}, playerId={}",
                        regionId,
                        playerId);
                // Last resort: directly delete Redis entry
                sessionService.deletePlayerSession(regionId, playerId);
            }

        } catch (Exception e) {
            log.error(
                    "Failed to force-destroy player session: regionId={}, playerId={}, sessionId={}",
                    regionId,
                    playerId,
                    sessionId,
                    e);
            // Last resort: directly delete Redis entry
            try {
                sessionService.deletePlayerSession(regionId, playerId);
            } catch (Exception ex) {
                log.error(
                        "Failed to delete player session entry as last resort: regionId={}, playerId={}",
                        regionId,
                        playerId,
                        ex);
            }
        }
    }
}
