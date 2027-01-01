package de.mhus.nimbus.world.control.api;

import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.FastTravelService;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import de.mhus.nimbus.world.shared.session.WPlayerSessionService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.HexMapImageService;
import de.mhus.nimbus.world.shared.world.HexMapImageService.HexMapImage;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.MapMarkerService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WProgressService;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/control/player/map")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Player Map", description = "Player map panel endpoints")
public class PlayerMapController extends BaseEditorController {

    private final WPlayerSessionService playerSessionService;
    private final WHexGridService hexGridService;
    private final HexSettingsService hexSettingsService;
    private final WWorldService worldService;
    private final WProgressService progressService;
    private final HexMapImageService mapImageService;
    private final WWorldInstanceService instanceService;
    private final MapMarkerService markerService;
    private final FastTravelService travelService;

    @GetMapping("/home")
    @Operation(summary = "Get player's current hex position, world position, and hex grid info")
    public ResponseEntity<?> getHome(HttpServletRequest request) {

        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);

        if (Strings.isBlank(worldId) || Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return bad("Not authenticated");
        }

        var playerId = PlayerId.of(userId, characterId).orElse(null);
        if (playerId == null) {
            return bad("Invalid playerId");
        }

        var world = worldService.getByWorldId(worldId).orElse(null);
        if (world == null) {
            return notFound("World not found");
        }

        int hexGridSize = world.getPublicData().getHexGridSize();
        if (hexGridSize <= 0) {
            return bad("World has no hex grid configured");
        }

        var session =
                playerSessionService.loadSession(worldId, playerId.getId()).orElse(null);
        if (session == null || session.getPosition() == null) {
            return notFound("Player session not found");
        }

        var pos = session.getPosition();
        int worldX = (int) Math.round(pos.getX());
        int worldZ = (int) Math.round(pos.getZ());

        HexVector2 hexPos =
                HexMathUtil.flatToHex(Vector2Int.builder().x(worldX).z(worldZ).build(), hexGridSize);

        var hexGrid = hexSettingsService
                .findHex(worldId, hexPos, epochOf(WorldId.unchecked(worldId)))
                .orElse(null);

        Map<String, Object> result = buildHexInfo(worldId, playerId.getId(), hexPos, hexGrid, hexGridSize);

        // Player position for the overlay
        result.put("playerWorldX", worldX);
        result.put("playerWorldZ", worldZ);

        return ResponseEntity.ok(result);
    }

    @GetMapping("/hex")
    @Operation(summary = "Get hex grid info for a specific hex position")
    public ResponseEntity<?> getHex(HttpServletRequest request, @RequestParam int q, @RequestParam int r) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);

        if (Strings.isBlank(worldId) || Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return bad("Not authenticated");
        }

        var playerId = PlayerId.of(userId, characterId).orElse(null);
        if (playerId == null) {
            return bad("Invalid playerId");
        }

        var world = worldService.getByWorldId(worldId).orElse(null);
        if (world == null) {
            return notFound("World not found");
        }

        int hexGridSize = world.getPublicData().getHexGridSize();
        if (hexGridSize <= 0) {
            return bad("World has no hex grid configured");
        }

        HexVector2 hexPos = HexVector2.builder().q(q).r(r).build();

        var hexGrid = hexSettingsService
                .findHex(worldId, hexPos, epochOf(WorldId.unchecked(worldId)))
                .orElse(null);
        if (hexGrid == null) {
            return notFound("Hex grid not found");
        }

        Map<String, Object> result = buildHexInfo(worldId, playerId.getId(), hexPos, hexGrid, hexGridSize);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/markers")
    @Operation(summary = "Get all markers the player sees in this world")
    public ResponseEntity<?> getMarkers(HttpServletRequest request) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        return ResponseEntity.ok(markerService.list(worldId, playerId.getId()));
    }

    @PostMapping("/markers")
    @Operation(summary = "Set the marker of the player, moves the one that is there")
    public ResponseEntity<?> setMarker(HttpServletRequest request, @RequestBody SetMarkerRequest body) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        if (body.x() == null || body.z() == null) {
            return bad("x and z required");
        }
        return ResponseEntity.ok(markerService.setCustom(worldId, playerId.getId(), body.x(), body.z()));
    }

    @DeleteMapping("/markers/{id}")
    @Operation(summary = "Delete a marker the player has set")
    public ResponseEntity<?> deleteMarker(HttpServletRequest request, @PathVariable String id) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        if (!markerService.deleteCustom(worldId, playerId.getId(), id)) {
            return notFound("Marker not found");
        }
        return ResponseEntity.noContent().build();
    }

    record SetMarkerRequest(Integer x, Integer z) {}

    @GetMapping("/travel")
    @Operation(summary = "Get the places the player can travel to")
    public ResponseEntity<?> getTravelPlaces(HttpServletRequest request) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        return ResponseEntity.ok(travelService.places(worldId, playerId.getId(), epochOf(WorldId.unchecked(worldId))));
    }

    @PostMapping("/travel")
    @Operation(summary = "Travel to one of the places")
    public ResponseEntity<?> travel(HttpServletRequest request, @RequestBody TravelRequest body) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        if (Strings.isBlank(body.id())) {
            return bad("id required");
        }
        if (!travelService.travel(worldId, playerId.getId(), epochOf(WorldId.unchecked(worldId)), body.id())) {
            return notFound("Place not found");
        }
        return ResponseEntity.noContent().build();
    }

    record TravelRequest(String id) {}

    private static PlayerId playerOf(HttpServletRequest request) {
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);
        if (Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return null;
        }
        return PlayerId.of(userId, characterId).orElse(null);
    }

    private Map<String, Object> buildHexInfo(
            String worldId, String playerId, HexVector2 hexPos, WHexGrid hexGrid, int hexGridSize) {
        WorldId wid = WorldId.unchecked(worldId);
        int epoch = epochOf(wid);

        // Load the player's explored hexes once, then check membership in-memory,
        // instead of one progress query per neighbor.
        Set<String> exploredHexKeys = new HashSet<>();
        for (var progress : progressService.findByWorldIdAndPlayerIdAndType(worldId, playerId, "EXPLORED_HEX")) {
            exploredHexKeys.add(progress.getQuest());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("q", hexPos.getQ());
        result.put("r", hexPos.getR());

        // Area of the image in the world
        int[] hexCenter = HexMathUtil.hexToCartesian(hexPos, hexGridSize);
        result.put("hexCenterX", hexCenter[0]);
        result.put("hexCenterZ", hexCenter[1]);
        result.put("hexGridSize", hexGridSize);
        result.put("hexGridWidth", HexMathUtil.getGridWidth(hexGridSize));

        if (hexGrid != null && hexGrid.getPublicData() != null) {
            result.put("name", hexGrid.getPublicData().getName());
            result.put("title", hexGrid.getPublicData().getTitle());
            result.put("description", hexGrid.getPublicData().getDescription());
            result.put("exists", true);
            putMapImage(result, wid, hexPos, epoch);
        } else {
            result.put("exists", false);
        }

        // Build neighbor info. Batch-load all 6 neighbor hex grids in a single
        // query (instead of one findByWorldIdAndPosition per edge).
        List<HexVector2> neighborPositions = new ArrayList<>();
        for (WHexGrid.EDGE edge : WHexGrid.EDGE.values()) {
            neighborPositions.add(HexMathUtil.getNeighborPosition(hexPos, edge));
        }
        Map<String, WHexGrid> neighborGrids =
                hexGridService.findByWorldIdAndPositions(worldId, neighborPositions, epoch);

        List<Map<String, Object>> neighbors = new ArrayList<>();
        for (WHexGrid.EDGE edge : WHexGrid.EDGE.values()) {
            HexVector2 neighborPos = HexMathUtil.getNeighborPosition(hexPos, edge);
            String hexKey = neighborPos.getQ() + ";" + neighborPos.getR();
            Map<String, Object> neighborInfo = new LinkedHashMap<>();
            neighborInfo.put("edge", edge.getShortName());
            neighborInfo.put("q", neighborPos.getQ());
            neighborInfo.put("r", neighborPos.getR());

            // Neighbor hex grid from the batch result
            var neighborGrid = neighborGrids.get(hexKey);
            neighborInfo.put("exists", neighborGrid != null);

            if (neighborGrid != null && neighborGrid.getPublicData() != null) {
                neighborInfo.put("name", neighborGrid.getPublicData().getName());
                neighborInfo.put("title", neighborGrid.getPublicData().getTitle());
            }

            // Check if player has explored this neighbor (in-memory, batched above)
            neighborInfo.put("explored", exploredHexKeys.contains(hexKey));

            neighbors.add(neighborInfo);
        }
        result.put("neighbors", neighbors);

        return result;
    }

    private void putMapImage(Map<String, Object> info, WorldId worldId, HexVector2 position, int epoch) {
        Optional<HexMapImage> image = mapImageService.find(worldId, position, epoch);
        info.put("mapImage", image.map(HexMapImage::path).orElse(null));
        // Browsers keep assets for a day, the version lets them load a new map
        info.put(
                "mapVersion",
                image.map(HexMapImage::createdAt).map(Instant::toEpochMilli).orElse(null));
    }

    /** Players must not see maps of epochs their instance has not reached. */
    private int epochOf(WorldId worldId) {
        if (!worldId.isInstance()) {
            return 0;
        }
        return instanceService
                .findByInstanceIdWithValidation(worldId.getId())
                .map(WWorldInstance::getEpoch)
                .orElse(0);
    }
}
