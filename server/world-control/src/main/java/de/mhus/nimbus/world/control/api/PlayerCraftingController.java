package de.mhus.nimbus.world.control.api;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.CraftingService;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/control/player/crafting")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Player Crafting", description = "Recipes of the player, crafting itself needs a station")
public class PlayerCraftingController extends BaseEditorController {

    private final CraftingService craftingService;

    @GetMapping("/recipes")
    @Operation(summary = "Get known recipes for the player, optionally filtered by category")
    public ResponseEntity<?> getKnownRecipes(
            @RequestParam(required = false) String category, HttpServletRequest request) {

        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);

        if (Strings.isBlank(worldId) || Strings.isBlank(userId) || Strings.isBlank(characterId)) {
            return bad("Not authenticated");
        }

        var parsedWorldId = WorldId.of(worldId).orElse(null);
        if (parsedWorldId == null) return bad("Invalid worldId");
        String regionWorldId = parsedWorldId.toRegionCollection().getId();
        String playerId = userId + ":" + characterId;

        // Get known recipe names
        List<String> knownNames = craftingService.getKnownRecipeNames(worldId, playerId);

        // Load recipe definitions and filter
        List<Map<String, Object>> recipes = new ArrayList<>();
        for (String recipeName : knownNames) {
            var recipeEntity = craftingService.findRecipeData(regionWorldId, recipeName);
            if (recipeEntity.isEmpty()) continue;
            var recipe = recipeEntity.get();
            if (category != null && !category.equals(recipe.getCategory())) continue;

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", recipeName);
            entry.put("category", recipe.getCategory());
            entry.put("minLevel", recipe.getMinLevel());
            entry.put("allowSpells", recipe.isAllowSpells());
            entry.put("allowedSpellWords", recipe.getAllowedSpellWords());
            entry.put("materials", recipe.getMaterials());
            entry.put("resultItemId", recipe.getResultItemId());
            entry.put("resultAmount", recipe.getResultAmount());
            entry.put("successChance", recipe.getSuccessChance());
            recipes.add(entry);
        }

        return ResponseEntity.ok(Map.of("recipes", recipes));
    }
}
