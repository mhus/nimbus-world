package de.mhus.nimbus.world.shared.region;

import de.mhus.nimbus.shared.types.WorldId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Puts items into the backpack of a character and takes them out again.
 * Stacks are counted, of a unique item every piece is an item of its own.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InventoryService {

    private final RCharacterService characterService;
    private final RItemService itemService;

    /**
     * Put an item into the backpack. New items are created if it is the template of a unique item.
     *
     * @return false if nothing was added
     */
    public boolean give(String characterId, WorldId worldId, String itemId, int amount) {
        if (amount <= 0) return false;
        if (ItemIds.isInstance(itemId)) {
            return amount == 1 && characterService.addBackpackItem(characterId, itemId, 1);
        }
        if (!RItemService.isUnique(itemService.resolve(worldId, itemId).orElse(null))) {
            return characterService.addBackpackItem(characterId, itemId, amount);
        }
        List<String> given = new ArrayList<>();
        for (int i = 0; i < amount; i++) {
            String created = itemService.create(worldId, itemId).getItemId();
            if (!characterService.addBackpackItem(characterId, created, 1)) {
                itemService.delete(worldId.getRegionId(), created);
                given.forEach(done -> {
                    characterService.removeBackpackItem(characterId, done, 1);
                    itemService.delete(worldId.getRegionId(), done);
                });
                return false;
            }
            given.add(created);
        }
        return true;
    }

    /**
     * Take exactly this item out of the backpack, it still exists and can be put somewhere else.
     *
     * @return false if the character does not have enough of it, nothing is taken then
     */
    public boolean take(String characterId, String itemId, int amount) {
        if (amount <= 0 || !characterService.removeBackpackItem(characterId, itemId, amount)) return false;
        clearShortcuts(characterId, itemId);
        return true;
    }

    /** Take an item out of the backpack for good. */
    public boolean consume(String characterId, String regionId, String itemId, int amount) {
        if (!take(characterId, itemId, amount)) return false;
        itemService.delete(regionId, itemId);
        return true;
    }

    /** What is in the backpack by template, recipes and quests do not know single items. */
    public static Map<String, Integer> countByTemplate(RCharacter character) {
        return backpack(character).entrySet().stream()
                .collect(Collectors.toMap(
                        entry -> ItemIds.templateOf(entry.getKey()), Map.Entry::getValue, Integer::sum, HashMap::new));
    }

    /**
     * Take items of a template out of the backpack, of unique ones those in the worst condition.
     *
     * @return the taken items with their amount to give them back or to delete them, empty if there are not enough
     */
    public Map<String, Integer> takeByTemplate(String characterId, String templateId, int amount) {
        RCharacter character = characterService.getCharacter(characterId).orElse(null);
        if (character == null || countByTemplate(character).getOrDefault(templateId, 0) < amount) return Map.of();

        Map<String, Integer> taken = new HashMap<>();
        int missing = amount;
        for (String itemId : worstFirst(character, templateId)) {
            if (missing <= 0) break;
            int part = Math.min(missing, backpack(character).get(itemId));
            if (!take(characterId, itemId, part)) break;
            taken.put(itemId, part);
            missing -= part;
        }
        if (missing > 0) {
            giveBack(characterId, taken);
            return Map.of();
        }
        return taken;
    }

    /** Undo a take. */
    public void giveBack(String characterId, Map<String, Integer> taken) {
        taken.forEach((itemId, amount) -> characterService.addBackpackItem(characterId, itemId, amount));
    }

    /** The taken items are used up. */
    public void discard(String regionId, Map<String, Integer> taken) {
        taken.keySet().forEach(itemId -> itemService.delete(regionId, itemId));
    }

    private List<String> worstFirst(RCharacter character, String templateId) {
        List<String> itemIds = backpack(character).keySet().stream()
                .filter(itemId -> templateId.equals(ItemIds.templateOf(itemId)))
                .toList();
        Map<String, Double> conditions = itemService.findAll(character.getRegionId(), itemIds).stream()
                .collect(Collectors.toMap(RItem::getItemId, RItem::getCondition));
        return itemIds.stream()
                .sorted(Comparator.comparingDouble(itemId -> conditions.getOrDefault(itemId, RItem.CONDITION_NEW)))
                .toList();
    }

    private void clearShortcuts(String characterId, String itemId) {
        RCharacter character = characterService.getCharacter(characterId).orElse(null);
        if (character == null
                || backpack(character).containsKey(itemId)
                || character.getPublicData() == null
                || character.getPublicData().getShortcuts() == null) return;
        character.getPublicData().getShortcuts().entrySet().stream()
                .filter(entry -> entry.getValue() != null
                        && itemId.equals(entry.getValue().getItemId()))
                .map(Map.Entry::getKey)
                .toList()
                .forEach(key -> characterService.clearShortcut(characterId, key));
    }

    private static Map<String, Integer> backpack(RCharacter character) {
        return character.getBackpack() == null || character.getBackpack().getItemIds() == null
                ? Map.of()
                : character.getBackpack().getItemIds();
    }
}
