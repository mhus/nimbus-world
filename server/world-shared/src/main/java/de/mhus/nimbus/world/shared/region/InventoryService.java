package de.mhus.nimbus.world.shared.region;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.generated.configs.WEARABLE_SLOT;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.OptimisticLockingFailureException;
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
                itemService.delete(RItemService.regionOf(worldId), created);
                given.forEach(done -> {
                    characterService.removeBackpackItem(characterId, done, 1);
                    itemService.delete(RItemService.regionOf(worldId), done);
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

    /**
     * Wear an item from the backpack. What was in the slot moves back into the backpack. An item for two hands needs
     * the other hand of the pair too, whatever one of them holds moves back as well.
     *
     * @return false if the item is not in the backpack or the slots have changed meanwhile, nothing is changed then
     */
    public boolean equip(RCharacter character, WorldId worldId, String itemId, WEARABLE_SLOT slot) {
        PlayerBackpack backpack = character.getBackpack();
        Map<WEARABLE_SLOT, String> worn =
                backpack == null || backpack.getWearingItemIds() == null ? Map.of() : backpack.getWearingItemIds();
        Map<WEARABLE_SLOT, String> expected = new EnumMap<>(WEARABLE_SLOT.class);
        expected.put(slot, worn.get(slot));

        Set<WEARABLE_SLOT> released = EnumSet.of(slot);
        WEARABLE_SLOT otherHand = Hands.partnerOf(slot);
        if (otherHand != null) {
            String otherItemId = worn.get(otherHand);
            expected.put(otherHand, otherItemId);
            if (otherItemId != null && (isTwoHanded(worldId, itemId) || isTwoHanded(worldId, otherItemId))) {
                released.add(otherHand);
            }
        }
        return characterService.equipItem(character.getId(), itemId, slot, expected, released);
    }

    private boolean isTwoHanded(WorldId worldId, String itemId) {
        return Hands.isTwoHanded(itemService.resolve(worldId, itemId).orElse(null));
    }

    /** Take an item out of the backpack for good. */
    public boolean consume(String characterId, String regionId, String itemId, int amount) {
        if (!take(characterId, itemId, amount)) return false;
        itemService.delete(regionId, itemId);
        return true;
    }

    /**
     * Replace everything that a character carries and save the character, as an editor does it.
     * Templates of unique items become new items, unique items that are missing now are deleted.
     *
     * @throws IllegalArgumentException if a unique item is used twice or does not belong to the character, nothing is
     *     changed then
     * @throws org.springframework.dao.OptimisticLockingFailureException if the character has changed since it was
     *     loaded, nothing is changed then
     */
    public void replaceBackpack(RCharacter character, PlayerBackpack requested) {
        WorldId region = WorldId.unchecked(WorldId.COLLECTION_REGION + ":" + character.getRegionId());
        Map<String, Integer> items = requested.getItemIds() == null ? Map.of() : requested.getItemIds();
        Map<WEARABLE_SLOT, String> worn =
                requested.getWearingItemIds() == null ? Map.of() : requested.getWearingItemIds();
        Set<String> owned = instancesOf(character.getBackpack()).collect(Collectors.toSet());
        Set<String> kept = new HashSet<>();
        instancesOf(requested).forEach(itemId -> {
            if (!owned.contains(itemId)) {
                throw new IllegalArgumentException("Item does not belong to the character: " + itemId);
            }
            if (!kept.add(itemId)) throw new IllegalArgumentException("A unique item exists only once: " + itemId);
        });

        List<String> created = new ArrayList<>();
        Map<String, Integer> newItems = new HashMap<>();
        items.forEach((itemId, amount) -> {
            if (amount == null || amount <= 0) return;
            if (isUniqueTemplate(region, itemId)) {
                IntStream.range(0, amount).forEach(i -> newItems.put(create(region, itemId, created), 1));
            } else {
                newItems.put(itemId, ItemIds.isInstance(itemId) ? 1 : amount);
            }
        });
        Map<WEARABLE_SLOT, String> newWorn = new EnumMap<>(WEARABLE_SLOT.class);
        worn.forEach((slot, itemId) -> {
            if (StringUtils.isBlank(itemId)) return;
            newWorn.put(slot, isUniqueTemplate(region, itemId) ? create(region, itemId, created) : itemId);
        });

        Set<String> removed =
                owned.stream().filter(itemId -> !kept.contains(itemId)).collect(Collectors.toSet());
        character.setBackpack(PlayerBackpack.builder()
                .itemIds(newItems)
                .wearingItemIds(newWorn)
                .activeHandPair(Hands.activePair(character.getBackpack()))
                .build());
        if (character.getPublicData() != null && character.getPublicData().getShortcuts() != null) {
            character
                    .getPublicData()
                    .getShortcuts()
                    .values()
                    .removeIf(shortcut -> shortcut != null && removed.contains(shortcut.getItemId()));
        }
        try {
            characterService.updateCharater(character);
        } catch (OptimisticLockingFailureException e) {
            created.forEach(itemId -> itemService.delete(character.getRegionId(), itemId));
            throw e;
        }
        removed.forEach(itemId -> itemService.delete(character.getRegionId(), itemId));
    }

    /** Whether two backpacks hold the same items, in the bag and worn. */
    public static boolean holdsSame(PlayerBackpack one, PlayerBackpack other) {
        return itemsOf(one).equals(itemsOf(other)) && wornOf(one).equals(wornOf(other));
    }

    private static Map<String, Integer> itemsOf(PlayerBackpack backpack) {
        return backpack == null || backpack.getItemIds() == null ? Map.of() : backpack.getItemIds();
    }

    private static Map<WEARABLE_SLOT, String> wornOf(PlayerBackpack backpack) {
        return backpack == null || backpack.getWearingItemIds() == null ? Map.of() : backpack.getWearingItemIds();
    }

    private String create(WorldId region, String templateId, List<String> created) {
        String itemId = itemService.create(region, templateId).getItemId();
        created.add(itemId);
        return itemId;
    }

    private boolean isUniqueTemplate(WorldId region, String itemId) {
        return !ItemIds.isInstance(itemId)
                && RItemService.isUnique(itemService.resolve(region, itemId).orElse(null));
    }

    private static Stream<String> instancesOf(PlayerBackpack backpack) {
        if (backpack == null) return Stream.empty();
        Stream<String> items = backpack.getItemIds() == null
                ? Stream.empty()
                : backpack.getItemIds().entrySet().stream()
                        .filter(entry -> entry.getValue() != null && entry.getValue() > 0)
                        .map(Map.Entry::getKey);
        Stream<String> worn =
                backpack.getWearingItemIds() == null ? Stream.empty() : backpack.getWearingItemIds().values().stream();
        return Stream.concat(items, worn).filter(itemId -> itemId != null && ItemIds.isInstance(itemId));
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
