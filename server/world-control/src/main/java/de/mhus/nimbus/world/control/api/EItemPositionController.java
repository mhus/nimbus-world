package de.mhus.nimbus.world.control.api;

import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.user.WorldRoles;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.access.RequireWorldRole;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import de.mhus.nimbus.world.shared.world.ItemPlacementService;
import de.mhus.nimbus.world.shared.world.WItemPosition;
import de.mhus.nimbus.world.shared.world.WItemPositionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.logging.log4j.util.Strings;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * REST Controller for ItemPosition CRUD operations.
 * Base path: /control/worlds/{worldId}/item-positions
 * <p>
 * ItemPositions are placed items in the world with position and rendering data (ItemBlockRef).
 * They reference Items and are addressed by their position, an item may lie at several places.
 * Note: universeId is not used in this context (universe/region servers are not relevant here).
 */
@RestController
@RequestMapping("/control/worlds/{worldId}/item-positions")
@RequiredArgsConstructor
@Tag(name = "ItemPositions", description = "Item position management (placed items in world)")
@RequireWorldRole(WorldRoles.EDITOR)
public class EItemPositionController extends BaseEditorController {

    private static final String NO_ITEM = "no item at this position";
    private static final String PLACE = "/{x},{y},{z}";

    private final WItemPositionService positionService;
    private final ItemPlacementService placementService;

    // DTOs
    public record ItemPositionDto(
            String itemId,
            ItemBlockRef publicData,
            String worldId,
            String chunk,
            List<Integer> epoches,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt) {}

    public record ItemPositionRequest(ItemBlockRef itemBlockRef) {}

    /**
     * Get the item at a position.
     * GET /control/worlds/{worldId}/item-positions/{x},{y},{z}
     */
    @GetMapping(PLACE)
    @Operation(summary = "Get the item at a position")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Item found"),
        @ApiResponse(responseCode = "404", description = "No item at this position")
    })
    public ResponseEntity<?> get(
            @Parameter(description = "World identifier") @PathVariable String worldId,
            @PathVariable int x,
            @PathVariable int y,
            @PathVariable int z,
            @Parameter(description = "Epoch of the item") @RequestParam(defaultValue = "0") int epoch) {
        Optional<WItemPosition> item = positionService.getItemAt(toWorldId(worldId), x, y, z, epoch);
        return item.isPresent() ? ResponseEntity.ok(item.get().getPublicData()) : notFound(NO_ITEM);
    }

    /**
     * List/search placed items of a world with optional chunk filter and pagination.
     * GET /control/worlds/{worldId}/item-positions?query=...&cx=0&cz=0&offset=0&limit=50
     */
    @GetMapping
    @Operation(summary = "List/search placed items")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Success"),
        @ApiResponse(responseCode = "400", description = "Invalid parameters")
    })
    public ResponseEntity<?> list(
            @Parameter(description = "World identifier") @PathVariable String worldId,
            @Parameter(description = "Search query") @RequestParam(required = false) String query,
            @Parameter(description = "Chunk X coordinate") @RequestParam(required = false) Integer cx,
            @Parameter(description = "Chunk Z coordinate") @RequestParam(required = false) Integer cz,
            @Parameter(description = "Epoch of the items") @RequestParam(defaultValue = "0") int epoch,
            @Parameter(description = "Pagination offset") @RequestParam(defaultValue = "0") int offset,
            @Parameter(description = "Pagination limit") @RequestParam(defaultValue = "50") int limit) {
        var validation = validatePagination(offset, limit);
        if (validation != null) return validation;

        List<WItemPosition> all = positionService.getAllItems(toWorldId(worldId), epoch);
        if (cx != null && cz != null) {
            String chunkKey = TypeUtil.toStringChunkCoord(cx, cz);
            all = all.stream().filter(item -> chunkKey.equals(item.getChunk())).toList();
        }
        if (Strings.isNotBlank(query)) {
            all = filterByQuery(all, query);
        }

        List<ItemBlockRef> publicDataList = all.stream()
                .skip(offset)
                .limit(limit)
                .map(WItemPosition::getPublicData)
                .toList();
        return ResponseEntity.ok(Map.of(
                "items", publicDataList,
                "count", all.size(),
                "limit", limit,
                "offset", offset));
    }

    /**
     * Put an item at a free position.
     * POST /control/worlds/{worldId}/item-positions
     */
    @PostMapping
    @Operation(summary = "Put an item at a free position")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Item placed"),
        @ApiResponse(responseCode = "400", description = "Invalid request"),
        @ApiResponse(responseCode = "409", description = "Another item lies there")
    })
    public ResponseEntity<?> create(
            @Parameter(description = "World identifier") @PathVariable String worldId,
            @Parameter(description = "Epoch of the item") @RequestParam(defaultValue = "0") int epoch,
            @RequestBody ItemPositionRequest request) {
        ItemBlockRef item = request.itemBlockRef();
        if (item == null || Strings.isBlank(item.getName()) || item.getPosition() == null) {
            return bad("itemBlockRef with name and position required");
        }
        Vector3 position = item.getPosition();
        WorldId world = toWorldId(worldId);
        if (positionService
                .getItemAt(world, floor(position.getX()), floor(position.getY()), floor(position.getZ()), epoch)
                .isPresent()) {
            return conflict("another item lies there");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(toDto(placementService.put(world, item, epoch)));
    }

    /**
     * Replace the item at a position.
     * PUT /control/worlds/{worldId}/item-positions/{x},{y},{z}
     */
    @PutMapping(PLACE)
    @Operation(summary = "Replace the item at a position")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Item replaced"),
        @ApiResponse(responseCode = "400", description = "Invalid request"),
        @ApiResponse(responseCode = "404", description = "No item at this position")
    })
    public ResponseEntity<?> update(
            @Parameter(description = "World identifier") @PathVariable String worldId,
            @PathVariable int x,
            @PathVariable int y,
            @PathVariable int z,
            @Parameter(description = "Epoch of the item") @RequestParam(defaultValue = "0") int epoch,
            @RequestBody ItemPositionRequest request) {
        ItemBlockRef item = request.itemBlockRef();
        if (item == null || Strings.isBlank(item.getName())) {
            return bad("itemBlockRef with name required");
        }
        WorldId world = toWorldId(worldId);
        if (positionService.getItemAt(world, x, y, z, epoch).isEmpty()) {
            return notFound(NO_ITEM);
        }
        item.setPosition(TypeUtil.vector3((double) x, y, z));
        return ResponseEntity.ok(toDto(placementService.put(world, item, epoch)));
    }

    /**
     * Remove the item at a position.
     * DELETE /control/worlds/{worldId}/item-positions/{x},{y},{z}
     */
    @DeleteMapping(PLACE)
    @Operation(summary = "Remove the item at a position")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Item removed"),
        @ApiResponse(responseCode = "404", description = "No item at this position")
    })
    public ResponseEntity<?> delete(
            @Parameter(description = "World identifier") @PathVariable String worldId,
            @PathVariable int x,
            @PathVariable int y,
            @PathVariable int z,
            @Parameter(description = "Epoch of the item") @RequestParam(defaultValue = "0") int epoch) {
        Vector3Int position = Vector3Int.builder().x(x).y(y).z(z).build();
        return placementService.remove(toWorldId(worldId), position, epoch).isPresent()
                ? ResponseEntity.noContent().build()
                : notFound(NO_ITEM);
    }

    // Helper methods

    private static WorldId toWorldId(String worldId) {
        return WorldId.of(worldId).orElseThrow(() -> new IllegalStateException("World ID not found in request"));
    }

    private static int floor(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    private ItemPositionDto toDto(WItemPosition item) {
        return new ItemPositionDto(
                item.getItemId(),
                item.getPublicData(),
                item.getWorldId(),
                item.getChunk(),
                item.getEpoches(),
                item.isEnabled(),
                item.getCreatedAt(),
                item.getUpdatedAt());
    }

    private List<WItemPosition> filterByQuery(List<WItemPosition> items, String query) {
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        return items.stream()
                .filter(item -> {
                    String itemId = item.getItemId();
                    ItemBlockRef publicData = item.getPublicData();
                    return (itemId != null && itemId.toLowerCase(Locale.ROOT).contains(lowerQuery))
                            || (publicData != null
                                    && publicData.getTexture() != null
                                    && publicData
                                            .getTexture()
                                            .toLowerCase(Locale.ROOT)
                                            .contains(lowerQuery));
                })
                .collect(Collectors.toList());
    }
}
