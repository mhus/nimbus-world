package de.mhus.nimbus.world.player.gameplay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.configs.PlayerBackpack;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.adventure.IncreaseExpAction;
import de.mhus.nimbus.world.player.service.GameplayService;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The client names the item it uses, the server must not believe that the player has it. */
@ExtendWith(MockitoExtension.class)
class ItemOwnershipTest {

    private static final String BOOK = "book";

    @Mock
    private RItemService playerItemService;

    @Mock
    private PlayerSession session;

    @InjectMocks
    private AdventureGameplay gameplay;

    private final JsonNode params = JsonMapper.builder().build().readTree("{\"itemId\":\"book\"}");

    @BeforeEach
    void setUp() {
        AdventureData data = new AdventureData();
        data.setCachedCharacterDocId("c1");
        PlayerBackpack backpack = new PlayerBackpack();
        backpack.setItemIds(new HashMap<>(Map.of("bread", 1)));
        data.setCachedBackpack(backpack);
        lenient().when(session.getGameplayData()).thenReturn(data);
        lenient().when(session.getWorldId()).thenReturn(WorldId.of("ymir:Mist").orElseThrow());
    }

    @Test
    void anItemThePlayerDoesNotHaveIsIgnored() {
        gameplay.onItemInteraction(session, "backpack", params);
        gameplay.onItemInteraction(session, BOOK, null);

        verify(playerItemService, never()).resolve(any(), anyString());
        assertThat(gameplay.resolveShortcutItemId(session, "backpack", params)).isNull();
    }

    @Test
    void anItemInTheBackpackIsUsed() {
        ((AdventureData) session.getGameplayData())
                .getCachedBackpack()
                .getItemIds()
                .put(BOOK, 1);

        gameplay.onItemInteraction(session, "backpack", params);

        verify(playerItemService).resolve(session.getWorldId(), BOOK);
    }

    @Test
    void noExperienceWhenNothingWasConsumed() {
        AdventureGameplay adventure = mock(AdventureGameplay.class);
        GameplayService gameplayService = mock(GameplayService.class);
        RCharacterService characterService = mock(RCharacterService.class);
        when(adventure.getGameplayService()).thenReturn(gameplayService);
        lenient().when(adventure.getCharacterService()).thenReturn(characterService);
        var item = de.mhus.nimbus.world.shared.world.WItem.builder()
                .name(BOOK)
                .publicData(new de.mhus.nimbus.generated.types.Item())
                .server(Map.of("act_exp", "50", "exp", "50"))
                .build();

        assertThat(new IncreaseExpAction(adventure).handleItemAction(session, item, "increaseExp", null))
                .isFalse();
        verify(gameplayService).reduceItem(session, BOOK, 1);
        verify(characterService, never()).addSkillExperience(anyString(), anyLong());
    }
}
