package de.mhus.nimbus.world.control.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.types.PlayerInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.dto.PlayerItemDto;
import de.mhus.nimbus.world.control.service.PlayerItemDtoService;
import de.mhus.nimbus.world.shared.access.RequireRegionMaintainer;
import de.mhus.nimbus.world.shared.region.InventoryService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.logging.log4j.util.Strings;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * REST Controller for managing RCharacter entities.
 * Provides CRUD operations for characters within regions.
 */
@RestController
@RequestMapping("/control/regions/{regionId}/characters")
@RequiredArgsConstructor
@RequireRegionMaintainer
public class RCharacterController extends BaseEditorController {

    private final RCharacterService characterService;
    private final InventoryService inventoryService;
    private final PlayerItemDtoService itemDtoService;

    // DTOs
    private static final String CHANGED =
            "The character has changed meanwhile, e.g. the player got an item. Please load it again";

    /** @param loadedBackpack what the editor has shown, the character is not saved if that has changed since then */
    public record CharacterRequest(
            String userId,
            String name,
            Map<String, Integer> skills,
            PlayerInfo publicData,
            PlayerBackpack backpack,
            Map<String, String> attributes,
            PlayerBackpack loadedBackpack) {}

    public record CharacterResponse(
            String id,
            String userId,
            String regionId,
            String name,
            Instant createdAt,
            Instant modifiedAt,
            PlayerInfo publicData,
            PlayerBackpack backpack,
            Map<String, Integer> skills,
            Map<String, String> attributes,
            Map<String, Integer> spellWords) {}

    /** @param items details of everything in the backpack and of what is worn */
    public record CharacterDetailResponse(@JsonUnwrapped CharacterResponse character, List<PlayerItemDto> items) {}

    public record SkillRequest(String skill, Integer level) {}

    public record SpellWordRequest(String word, Integer xp) {}

    private CharacterResponse toResponse(RCharacter character) {
        return new CharacterResponse(
                character.getId(),
                character.getUserId(),
                character.getRegionId(),
                character.getName(),
                character.getCreatedAt(),
                character.getModifiedAt(),
                character.getPublicData(),
                character.getBackpack(),
                character.getSkills(),
                character.getAttributes(),
                character.getSpellWords());
    }

    private CharacterDetailResponse toDetailResponse(RCharacter character) {
        Map<String, Integer> amounts = new HashMap<>();
        PlayerBackpack backpack = character.getBackpack();
        if (backpack != null && backpack.getItemIds() != null) amounts.putAll(backpack.getItemIds());
        if (backpack != null && backpack.getWearingItemIds() != null) {
            backpack.getWearingItemIds().values().forEach(itemId -> amounts.putIfAbsent(itemId, 1));
        }
        WorldId region = WorldId.unchecked(WorldId.COLLECTION_REGION + ":" + character.getRegionId());
        return new CharacterDetailResponse(toResponse(character), itemDtoService.ofBackpack(region, amounts));
    }

    private void save(RCharacter character, PlayerBackpack backpack) {
        if (backpack == null) {
            characterService.updateCharater(character);
        } else {
            inventoryService.replaceBackpack(character, backpack);
        }
    }

    /**
     * List all characters in a region
     * GET /control/regions/{regionId}/characters?userId=... (optional)
     * If userId is provided, filters characters by user
     * If userId is not provided, returns all characters in the region
     */
    @GetMapping
    public ResponseEntity<?> list(
            @PathVariable String regionId, @RequestParam(name = "userId", required = false) String userId) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        try {
            List<CharacterResponse> result;
            if (Strings.isBlank(userId)) {
                // List all characters in region
                result = characterService.listCharactersByRegion(regionId).stream()
                        .map(this::toResponse)
                        .toList();
            } else {
                // List characters for specific user
                result = characterService.listCharacters(userId, regionId).stream()
                        .map(this::toResponse)
                        .toList();
            }
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return bad(e.getMessage());
        }
    }

    /**
     * Get character by ID
     * GET /control/regions/{regionId}/character/{characterId}
     */
    @GetMapping("/{characterId}")
    public ResponseEntity<?> get(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId)) {
            return bad("userId parameter is required");
        }

        if (Strings.isBlank(name)) {
            return bad("title parameter is required");
        }

        return characterService
                .getCharacter(userId, regionId, name)
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(toDetailResponse(c)))
                .orElseGet(
                        () -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Character not found")));
    }

    /**
     * Create new character
     * POST /control/regions/{regionId}/character
     */
    @PostMapping
    public ResponseEntity<?> create(@PathVariable String regionId, @RequestBody CharacterRequest request) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        if (Strings.isBlank(request.userId())) {
            return bad("userId is required");
        }

        if (Strings.isBlank(request.name())) {
            return bad("title is required");
        }

        try {
            // Use title from publicData as the initial display name; falls
            // back to the character name when no publicData is provided.
            String title = request.publicData() != null ? request.publicData().getTitle() : null;

            RCharacter created = characterService.createCharacter(request.userId(), regionId, request.name(), title);

            // Update publicData if provided (merge with defaults)
            if (request.publicData() != null) {
                created.setPublicData(request.publicData());
            }

            // Set attributes if provided
            if (request.attributes() != null && !request.attributes().isEmpty()) {
                created.setAttributes(request.attributes());
            }

            // Set skills if provided
            if (request.skills() != null && !request.skills().isEmpty()) {
                created.setSkills(request.skills());
            }

            save(created, request.backpack());

            return ResponseEntity.created(URI.create("/control/regions/" + regionId + "/character/" + created.getId()))
                    .body(toDetailResponse(created));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return bad(e.getMessage());
        }
    }

    /**
     * Update character
     * PUT /control/regions/{regionId}/character/{characterId}
     */
    @PutMapping("/{characterId}")
    public ResponseEntity<?> update(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name,
            @RequestBody CharacterRequest request) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId)) {
            return bad("userId parameter is required");
        }

        if (Strings.isBlank(name)) {
            return bad("title parameter is required");
        }

        try {
            // Load existing character
            RCharacter updated =
                    characterService.getCharacter(userId, regionId, name).orElse(null);
            if (updated == null) return notFound("Character not found");
            if (request.loadedBackpack() != null
                    && !InventoryService.holdsSame(request.loadedBackpack(), updated.getBackpack())) {
                return conflict(CHANGED);
            }

            // Update publicData if provided
            if (request.publicData() != null) {
                updated.setPublicData(request.publicData());
            }

            // Update attributes if provided
            if (request.attributes() != null) {
                updated.setAttributes(request.attributes());
            }

            // Update skills if provided
            if (request.skills() != null) {
                updated.setSkills(request.skills());
            }

            // Save and return
            save(updated, request.backpack());
            return ResponseEntity.ok(toDetailResponse(updated));
        } catch (OptimisticLockingFailureException e) {
            return conflict(CHANGED);
        } catch (IllegalArgumentException e) {
            return bad(e.getMessage());
        }
    }

    /**
     * Delete character
     * DELETE /control/regions/{regionId}/character/{characterId}
     */
    @DeleteMapping("/{characterId}")
    public ResponseEntity<?> delete(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId)) {
            return bad("userId parameter is required");
        }

        if (Strings.isBlank(name)) {
            return bad("title parameter is required");
        }

        try {
            characterService.deleteCharacter(userId, regionId, name);
            return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
        } catch (IllegalArgumentException e) {
            return notFound(e.getMessage());
        }
    }

    /**
     * Set skill level
     * PUT /control/regions/{regionId}/character/{characterId}/skills/{skill}
     */
    @PutMapping("/{characterId}/skills/{skill}")
    public ResponseEntity<?> setSkill(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @PathVariable String skill,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name,
            @RequestBody SkillRequest request) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId) || Strings.isBlank(name)) {
            return bad("userId and title parameters are required");
        }

        if (request.level() == null) {
            return bad("level is required");
        }

        try {
            RCharacter updated = characterService.setSkill(userId, regionId, name, skill, request.level());
            return ResponseEntity.ok(toResponse(updated));
        } catch (IllegalArgumentException e) {
            return notFound(e.getMessage());
        }
    }

    /**
     * Increment skill level
     * POST /control/regions/{regionId}/character/{characterId}/skills/{skill}/increment
     */
    @PostMapping("/{characterId}/skills/{skill}/increment")
    public ResponseEntity<?> incrementSkill(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @PathVariable String skill,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name,
            @RequestParam(name = "delta", defaultValue = "1") int delta) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId) || Strings.isBlank(name)) {
            return bad("userId and title parameters are required");
        }

        try {
            RCharacter updated = characterService.incrementSkill(userId, regionId, name, skill, delta);
            return ResponseEntity.ok(toResponse(updated));
        } catch (IllegalArgumentException e) {
            return notFound(e.getMessage());
        }
    }

    /**
     * Set spell word XP (learn word if not known, or update XP)
     * PUT /control/regions/{regionId}/characters/{characterId}/spell-words/{word}
     */
    @PutMapping("/{characterId}/spell-words/{word}")
    public ResponseEntity<?> setSpellWord(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @PathVariable String word,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name,
            @RequestBody SpellWordRequest request) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId) || Strings.isBlank(name)) {
            return bad("userId and name parameters are required");
        }

        if (request.xp() == null) {
            return bad("xp is required");
        }

        try {
            RCharacter c = characterService
                    .getCharacter(userId, regionId, name)
                    .orElseThrow(() -> new IllegalArgumentException("Character not found"));
            characterService.setSpellWordXp(c.getId(), word, request.xp());
            RCharacter updated =
                    characterService.getCharacter(userId, regionId, name).orElseThrow();
            return ResponseEntity.ok(toResponse(updated));
        } catch (IllegalArgumentException e) {
            return notFound(e.getMessage());
        }
    }

    /**
     * Remove a spell word
     * DELETE /control/regions/{regionId}/characters/{characterId}/spell-words/{word}
     */
    @DeleteMapping("/{characterId}/spell-words/{word}")
    public ResponseEntity<?> removeSpellWord(
            @PathVariable String regionId,
            @PathVariable String characterId,
            @PathVariable String word,
            @RequestParam(name = "userId") String userId,
            @RequestParam(name = "name") String name) {

        var error = validateId(regionId, "regionId");
        if (error != null) return error;

        var error2 = validateId(characterId, "characterId");
        if (error2 != null) return error2;

        if (Strings.isBlank(userId) || Strings.isBlank(name)) {
            return bad("userId and name parameters are required");
        }

        try {
            RCharacter c = characterService
                    .getCharacter(userId, regionId, name)
                    .orElseThrow(() -> new IllegalArgumentException("Character not found"));
            characterService.removeSpellWord(c.getId(), word);
            RCharacter updated =
                    characterService.getCharacter(userId, regionId, name).orElseThrow();
            return ResponseEntity.ok(toResponse(updated));
        } catch (IllegalArgumentException e) {
            return notFound(e.getMessage());
        }
    }
}
