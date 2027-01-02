package de.mhus.nimbus.world.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.region.InventoryService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.world.SpellWordService;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WItemService;
import de.mhus.nimbus.world.shared.world.WProgressService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CraftingServiceTest {

    private static final WorldId REGION = WorldId.unchecked("@region:r1");
    private static final Map<String, Integer> OLD_SWORD = Map.of("sword~a", 1);

    private static final CraftingService.Station SMITHY = new CraftingService.Station("smithing", true);

    private RCharacter character;
    private final WAnythingService anythingService = mock(WAnythingService.class);
    private final RCharacterService characterService = mock(RCharacterService.class);
    private final InventoryService inventory = mock(InventoryService.class);
    private final CraftingService crafting = new CraftingService(
            anythingService,
            mock(WItemService.class),
            mock(WProgressService.class),
            mock(SpellWordService.class),
            characterService,
            inventory);

    @BeforeEach
    void setUp() {
        WAnything recipe = WAnything.builder()
                .type("smithing")
                .data(Map.of(
                        "materials",
                        Map.of("sword", 1),
                        "resultItemId",
                        "golden_sword",
                        "resultAmount",
                        1,
                        "minLevel",
                        2,
                        "xpReward",
                        20,
                        "allowSpells",
                        true,
                        "allowedSpellWords",
                        List.of("fire")))
                .build();
        when(anythingService.findByWorldIdAndCollectionAndName(anyString(), anyString(), anyString()))
                .thenReturn(Optional.of(recipe));
        character = RCharacter.builder()
                .id("c1")
                .regionId("r1")
                .skills(new HashMap<>(Map.of("crafting_smithing", 2)))
                .backpack(PlayerBackpack.builder().itemIds(OLD_SWORD).build())
                .build();
        when(characterService.getCharacter("c1")).thenReturn(Optional.of(character));
        when(inventory.takeByTemplate("c1", "sword", 1)).thenReturn(OLD_SWORD);
    }

    @Test
    void aUniqueItemIsUsedUpAsMaterial() {
        when(inventory.give("c1", REGION, "golden_sword", 1)).thenReturn(true);

        assertThat(craft()).contains(new CraftingService.CraftedItem("golden_sword", 20));

        verify(inventory).discard("r1", OLD_SWORD);
        verify(characterService).addSkillExperience("c1", 20);
    }

    @Test
    void theMaterialComesBackIfThereIsNoResult() {
        when(inventory.give(anyString(), any(), anyString(), anyInt())).thenReturn(false);

        assertThat(craft()).isEmpty();

        verify(inventory).giveBack("c1", OLD_SWORD);
        verify(inventory, never()).discard(any(), any());
        verify(characterService, never()).addSkillExperience(anyString(), anyLong());
    }

    @Test
    void theStationHasToFitToTheRecipe() {
        assertThat(craft(new CraftingService.Station("weaving", true), null)).isEmpty();

        verify(inventory, never()).takeByTemplate(any(), any(), anyInt());
    }

    @Test
    void theLevelHasToBeHighEnough() {
        character.getSkills().put("crafting_smithing", 1);

        assertThat(craft()).isEmpty();

        verify(inventory, never()).takeByTemplate(any(), any(), anyInt());
    }

    @Test
    void onlyAllowedSpellWordsCanBeUsed() {
        assertThat(craft(SMITHY, List.of("ice"))).isEmpty();

        verify(inventory, never()).takeByTemplate(any(), any(), anyInt());
    }

    @Test
    void aStationWithoutSpellsMakesTheNormalItem() {
        when(inventory.give("c1", REGION, "golden_sword", 1)).thenReturn(true);

        assertThat(craft(new CraftingService.Station("smithing", false), List.of("fire")))
                .map(CraftingService.CraftedItem::itemId)
                .contains("golden_sword");
    }

    private Optional<CraftingService.CraftedItem> craft() {
        return craft(SMITHY, null);
    }

    private Optional<CraftingService.CraftedItem> craft(CraftingService.Station station, List<String> spellWords) {
        return crafting.craft("r1:w1", REGION, "c1", "@p:c1", station, "golden_sword", spellWords);
    }
}
