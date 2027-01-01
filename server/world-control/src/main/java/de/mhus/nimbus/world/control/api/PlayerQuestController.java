package de.mhus.nimbus.world.control.api;

import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import de.mhus.nimbus.world.shared.world.PlayerQuestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.apache.logging.log4j.util.Strings;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/control/player/quests")
@RequiredArgsConstructor
@Tag(name = "Player Quests", description = "Quests of the player and which one is active")
public class PlayerQuestController extends BaseEditorController {

    private final PlayerQuestService questService;

    @GetMapping
    @Operation(summary = "Get the quests the player can work on, the active one is the first")
    public ResponseEntity<?> getQuests(HttpServletRequest request) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        return ResponseEntity.ok(questService.view(worldId, playerId.getId()).quests());
    }

    @PutMapping("/active")
    @Operation(summary = "Choose the quest the player follows")
    public ResponseEntity<?> setActive(HttpServletRequest request, @RequestBody SetActiveRequest body) {
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        PlayerId playerId = playerOf(request);
        if (Strings.isBlank(worldId) || playerId == null) {
            return bad("Not authenticated");
        }
        if (Strings.isBlank(body.name())) {
            return bad("name required");
        }
        if (!questService.activate(worldId, playerId.getId(), body.name())) {
            return notFound("Quest not found");
        }
        return ResponseEntity.noContent().build();
    }

    record SetActiveRequest(String name) {}

    private static PlayerId playerOf(HttpServletRequest request) {
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);
        if (Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return null;
        }
        return PlayerId.of(userId, characterId).orElse(null);
    }
}
