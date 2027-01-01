package de.mhus.nimbus.world.control.api;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.dto.PlayerItemDto;
import de.mhus.nimbus.world.control.service.PlayerItemDtoService;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.region.InventoryService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import de.mhus.nimbus.world.shared.session.WSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * REST Controller for player wearing operations.
 * Allows players to equip/unequip items from backpack to wearing slots.
 * Accessible by players under /control/player/wearing.
 */
@RestController
@RequestMapping("/control/player/wearing")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Player Wearing", description = "Equip and unequip items to wearing slots")
public class PlayerWearingController extends BaseEditorController {

    private final RCharacterService characterService;
    private final InventoryService inventoryService;
    private final PlayerItemDtoService itemDtoService;
    private final WorldClientService worldClientService;
    private final WSessionService wSessionService;

    @GetMapping
    @Operation(summary = "Get backpack items and wearing items with enriched info")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Wearing data returned"),
        @ApiResponse(responseCode = "400", description = "Not authenticated"),
        @ApiResponse(responseCode = "404", description = "Character not found")
    })
    public ResponseEntity<?> getWearingData(HttpServletRequest request) {

        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);

        log.debug("GET wearing: worldId={}, userId={}, characterId={}", worldId, userId, characterId);

        if (Strings.isBlank(worldId) || Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return bad("Not authenticated");
        }

        var parsedWorldId = WorldId.of(worldId).orElse(null);
        if (parsedWorldId == null) {
            return bad("Invalid worldId format");
        }

        var character = findCharacter(worldId, userId, characterId);
        if (character == null) {
            return notFound("Character not found");
        }

        PlayerBackpack backpack = character.getBackpack();
        Map<String, Integer> itemIds = backpack != null ? backpack.getItemIds() : null;
        Map<WEARABLE_SLOT, String> wearingItemIds = backpack != null ? backpack.getWearingItemIds() : null;

        Map<String, PlayerItemDto> wearingItems = new LinkedHashMap<>();
        for (WEARABLE_SLOT slot : WEARABLE_SLOT.values()) {
            String itemId = wearingItemIds != null ? wearingItemIds.get(slot) : null;
            wearingItems.put(slot.name(), itemId != null ? itemDtoService.of(parsedWorldId, itemId, 1) : null);
        }

        return ResponseEntity.ok(Map.of(
                "worldId",
                worldId,
                "activeHandPair",
                Hands.activePair(backpack),
                "backpackItems",
                itemDtoService.ofBackpack(parsedWorldId, itemIds),
                "wearingItems",
                wearingItems));
    }

    @PostMapping("/equip")
    @Operation(summary = "Equip an item from backpack to a wearing slot")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Item equipped"),
        @ApiResponse(responseCode = "400", description = "Invalid request"),
        @ApiResponse(responseCode = "404", description = "Character or item not found")
    })
    public ResponseEntity<?> equip(@RequestBody EquipRequest body, HttpServletRequest request) {

        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);

        log.debug(
                "POST equip: worldId={}, userId={}, characterId={}, itemId={}, slot={}",
                worldId,
                userId,
                characterId,
                body != null ? body.itemId() : null,
                body != null ? body.slot() : null);

        if (Strings.isBlank(worldId) || Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return bad("Not authenticated");
        }

        if (body == null || Strings.isBlank(body.itemId()) || body.slot() == null) {
            return bad("itemId and slot required");
        }

        var character = findCharacter(worldId, userId, characterId);
        if (character == null) {
            return notFound("Character not found");
        }

        PlayerBackpack backpack = character.getBackpack();
        if (backpack == null) {
            return bad("No backpack");
        }

        Map<String, Integer> itemIds = backpack.getItemIds();
        if (itemIds == null || !itemIds.containsKey(body.itemId())) {
            return bad("Item not in backpack");
        }

        WEARABLE_SLOT slot = body.slot();

        var parsedWorldId = WorldId.of(worldId).orElse(null);
        if (parsedWorldId == null) {
            return bad("Invalid worldId format");
        }

        // Validate that the item is allowed in this slot (wearableSlots contains group names)
        List<String> wearableSlots =
                itemDtoService.of(parsedWorldId, body.itemId(), 1).wearableSlots();
        if (wearableSlots != null && !wearableSlots.contains(slotToGroup(slot))) {
            return bad("Item cannot be equipped in slot " + slot.name());
        }

        boolean updated = inventoryService.equip(character, parsedWorldId, body.itemId(), slot);
        if (!updated) {
            return bad("Failed to equip item (concurrent modification or item not in backpack)");
        }

        log.info(
                "Equipped item: userId={}, characterId={}, itemId={}, slot={}",
                userId,
                characterId,
                body.itemId(),
                slot);
        notifyPlayer(worldId, request);
        return ResponseEntity.ok(Map.of("success", true));
    }

    @PostMapping("/unequip")
    @Operation(summary = "Unequip an item from a wearing slot back to backpack")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Item unequipped"),
        @ApiResponse(responseCode = "400", description = "Invalid request"),
        @ApiResponse(responseCode = "404", description = "Character not found")
    })
    public ResponseEntity<?> unequip(@RequestBody UnequipRequest body, HttpServletRequest request) {

        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);

        log.debug(
                "POST unequip: worldId={}, userId={}, characterId={}, slot={}",
                worldId,
                userId,
                characterId,
                body != null ? body.slot() : null);

        if (Strings.isBlank(worldId) || Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return bad("Not authenticated");
        }

        if (body == null || body.slot() == null) {
            return bad("slot required");
        }

        var character = findCharacter(worldId, userId, characterId);
        if (character == null) {
            return notFound("Character not found");
        }

        PlayerBackpack backpack = character.getBackpack();
        if (backpack == null) {
            return bad("No backpack");
        }

        Map<WEARABLE_SLOT, String> wearingItemIds = backpack.getWearingItemIds();
        if (wearingItemIds == null || !wearingItemIds.containsKey(body.slot())) {
            return bad("Slot is empty");
        }

        String itemId = wearingItemIds.get(body.slot());

        // Atomic update via MongoTemplate
        boolean updated = characterService.unequipItem(character.getId(), body.slot(), itemId);
        if (!updated) {
            return bad("Failed to unequip item (concurrent modification or slot mismatch)");
        }

        log.info(
                "Unequipped item: userId={}, characterId={}, itemId={}, slot={}",
                userId,
                characterId,
                itemId,
                body.slot());
        notifyPlayer(worldId, request);
        return ResponseEntity.ok(Map.of("success", true));
    }

    private void notifyPlayer(String worldId, HttpServletRequest request) {
        String sessionId = (String) request.getAttribute(AccessFilterBase.ATTR_SESSION_ID);
        if (Strings.isBlank(sessionId)) {
            log.warn("No sessionId available, cannot notify player of wearing change");
            return;
        }
        var wSession = wSessionService.getWithPlayerUrl(sessionId);
        if (wSession.isEmpty() || Strings.isBlank(wSession.get().getPlayerUrl())) {
            log.warn("No player URL available for session {}, cannot notify player of wearing change", sessionId);
            return;
        }
        worldClientService.sendPlayerCommand(
                worldId, sessionId, wSession.get().getPlayerUrl(), "WearingModified", List.of(), null);
    }

    private RCharacter findCharacter(String worldId, String userId, String characterId) {
        var parsedWorldId = WorldId.of(worldId).orElse(null);
        if (parsedWorldId == null) {
            return null;
        }
        String regionId = parsedWorldId.getRegionId();
        Optional<RCharacter> characterOpt = characterService.getCharacter(userId, regionId, characterId);
        return characterOpt.orElse(null);
    }

    private String slotToGroup(WEARABLE_SLOT slot) {
        return switch (slot) {
            case HEAD -> "HEAD";
            case BODY -> "BODY";
            case ARMS -> "ARMS";
            case LEGS -> "LEGS";
            case FEET -> "FEET";
            case NECK -> "NECK";
            case LEFT_RING, RIGHT_RING -> "RING";
            case LEFT_HAND_1, RIGHT_HAND_1, LEFT_HAND_2, RIGHT_HAND_2 -> "HAND";
            default -> slot.name();
        };
    }

    record EquipRequest(String itemId, WEARABLE_SLOT slot) {}

    record UnequipRequest(WEARABLE_SLOT slot) {}
}
