package de.mhus.nimbus.world.control.dialog.effects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.mhus.nimbus.world.control.dialog.DialogContext;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Effect;
import de.mhus.nimbus.world.control.dialog.DialogEffectExecutor;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.session.WSession;
import de.mhus.nimbus.world.shared.session.WSessionService;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DialogEffectExecutorTest {

    private static final String WORLD = "earth:town::abc";

    private final RCharacterService characterService = mock(RCharacterService.class);
    private final WorldClientService worldClientService = mock(WorldClientService.class);
    private final WItemService itemService = mock(WItemService.class);
    private final SessionCommandService sessionCommandService = mock(SessionCommandService.class);
    private final WSessionService sessionService = mock(WSessionService.class);
    private final ItemNotifier itemNotifier =
            new ItemNotifier(itemService, sessionCommandService, sessionService, worldClientService);
    private final RCharacter character = mock(RCharacter.class);
    private final DialogContext context = DialogContext.builder()
            .worldId(WORLD)
            .playbookName("miller")
            .playerId("@tom:tom")
            .sessionId("s1")
            .character(character)
            .build();
    private DialogEffectExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new DialogEffectExecutor(List.of(
                new TakeItemEffectHandler(characterService, itemNotifier),
                new SetLogicEffectHandler(worldClientService),
                new GiveItemEffectHandler(characterService, itemNotifier)));
        executor.init();
        when(character.getId()).thenReturn("c1");
        when(characterService.addBackpackItem("c1", "bread", 3)).thenReturn(true);
    }

    @Test
    void theRewardFollowsTheItemAndTheStage() throws Exception {
        when(characterService.removeBackpackItem("c1", "key", 1)).thenReturn(true);
        when(worldClientService.applyLogic(any(), any(), any())).thenReturn(Set.of("key.stage"));
        when(sessionService.getWithPlayerUrl("s1"))
                .thenReturn(Optional.of(
                        WSession.builder().playerUrl("http://player").build()));

        assertThat(executor.executeAll(reward(), context)).isTrue();

        verify(worldClientService)
                .applyLogic(
                        WORLD,
                        List.of("state.key.stage = (state.key.stage == 'found' ? 'done' : state.key.stage)"),
                        "dialog:miller");
        verify(characterService).addBackpackItem("c1", "bread", 3);
        verify(worldClientService, times(2))
                .sendPlayerCommand(WORLD, "s1", "http://player", "BackpackModified", List.of(), null);
        verify(sessionCommandService).sendToPlayer("@tom:tom", "notification", List.of("3", "", "- 1 key"));
        verify(sessionCommandService).sendToPlayer("@tom:tom", "notification", List.of("3", "", "+ 3 bread"));
    }

    @Test
    void thereIsNoRewardWithoutTheItem() throws Exception {
        assertThat(executor.executeAll(reward(), context)).isFalse();

        verify(worldClientService, never()).applyLogic(any(), any(), any());
        verify(characterService, never()).addBackpackItem(any(), any(), anyInt());
    }

    @Test
    void thereIsNoRewardForAStageThatIsOver() throws Exception {
        when(characterService.removeBackpackItem("c1", "key", 1)).thenReturn(true);
        when(worldClientService.applyLogic(any(), any(), any())).thenReturn(Set.of());

        assertThat(executor.executeAll(reward(), context)).isFalse();

        verify(characterService, never()).addBackpackItem(any(), any(), anyInt());
    }

    private static List<Effect> reward() throws Exception {
        return List.of(new ObjectMapper().readValue("""
                        [
                          {"type": "takeItem", "item": "key"},
                          {"type": "setLogic", "flag": "key.stage", "from": "found", "value": "done"},
                          {"type": "giveItem", "item": "bread", "count": 3}
                        ]
                        """, Effect[].class));
    }
}
