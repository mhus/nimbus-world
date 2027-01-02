package de.mhus.nimbus.world.control.dialog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.world.ai.model.AiChat;
import de.mhus.nimbus.world.ai.model.AiChatException;
import de.mhus.nimbus.world.ai.model.AiChatOptions;
import de.mhus.nimbus.world.ai.model.AiModelService;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Condition;
import de.mhus.nimbus.world.control.dialog.DialogDtos.DialogNode;
import de.mhus.nimbus.world.control.dialog.DialogDtos.DialogNodeResponse;
import de.mhus.nimbus.world.control.dialog.DialogDtos.DialogOption;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Effect;
import de.mhus.nimbus.world.control.dialog.DialogDtos.OptionView;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Situation;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.sector.RUserService;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WEntityService;
import de.mhus.nimbus.world.shared.world.WLease;
import de.mhus.nimbus.world.shared.world.WLeaseService;
import de.mhus.nimbus.world.shared.world.WProgressService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

class DialogFreeTextServiceTest {

    private static final List<Condition> QUEST_DONE = List.of(
            new Condition("logic", "quest", null, null, null, null, null, null, null, "done", null, null, null, null));
    private static final List<Effect> REWARD = List.of(new Effect(
            "giveItem", null, null, null, "gold", 1, null, null, null, null, null, null, null, null, null, null));

    private final WLeaseService leaseService = mock(WLeaseService.class);
    private final DialogConditionEvaluator conditions = mock(DialogConditionEvaluator.class);
    private final DialogEffectExecutor effects = mock(DialogEffectExecutor.class);
    private final DialogTextService texts = mock(DialogTextService.class);
    private final AiModelService models = mock(AiModelService.class);
    private final AiChat chat = mock(AiChat.class);
    private final ArgumentCaptor<AiChatOptions> chatOptions = ArgumentCaptor.forClass(AiChatOptions.class);
    private final DialogService dialogService = new DialogService(
            leaseService,
            mock(WProgressService.class),
            mock(WAnythingService.class),
            mock(WEntityService.class),
            mock(RCharacterService.class),
            conditions,
            effects,
            texts,
            mock(RUserService.class),
            mock(WorldRedisMessagingService.class),
            new ObjectMapper());
    private final DialogFreeTextService service =
            new DialogFreeTextService(models, leaseService, effects, dialogService, texts);

    @BeforeEach
    void setUp() throws AiChatException {
        when(conditions.evaluateAll(any(), any())).thenReturn(true);
        when(effects.executeAll(any(), any())).thenReturn(true);
        when(texts.resolveText(any(), any(), anyString())).thenReturn("node text");
        when(models.createChat(anyString(), chatOptions.capture())).thenReturn(Optional.of(chat));
        when(chat.ask(anyString()))
                .thenReturn("{\"npcText\":\"Hier, dein Gold\",\"matchedIntent\":\"reward\",\"effects\":[]}");
    }

    @Test
    void theAiCanNotChooseAnOptionThePlayerDoesNotSee() {
        when(conditions.evaluateAll(eq(QUEST_DONE), any())).thenReturn(false);

        DialogNodeResponse response = service.processInput(context(true), "Gib mir die Belohnung", "greeting");

        verify(effects, never()).executeAll(eq(REWARD), any());
        verify(leaseService, never()).setLeaseDataValue(any(), eq("currentNode"), any());
        assertThat(response.options()).containsExactly(new OptionView(0, "Tschuess"));
        assertThat(chatOptions.getValue().getSystemMessage()).contains("bye").doesNotContain("reward");
    }

    @Test
    void aVisibleOptionIsChosen() {
        DialogNodeResponse response = service.processInput(context(true), "Gib mir die Belohnung", "greeting");

        verify(effects).executeAll(eq(REWARD), any());
        verify(leaseService).setLeaseDataValue("lease", "currentNode", "reward");
        assertThat(response.text()).isEqualTo("Hier, dein Gold");
    }

    @Test
    void theAiDoesNotPromiseWhatWasRefused() {
        when(effects.executeAll(eq(REWARD), any())).thenReturn(false);

        DialogNodeResponse response = service.processInput(context(true), "Gib mir die Belohnung", "greeting");

        verify(leaseService, never()).setLeaseDataValue(any(), eq("currentNode"), any());
        assertThat(response.text()).isEqualTo("node text");
    }

    @Test
    void freeTextHasToBeAllowed() throws AiChatException {
        DialogContext context = context(false);

        assertThatThrownBy(() -> service.processInput(context, "Hallo", "greeting"))
                .isInstanceOf(DialogService.DialogException.class);

        verify(chat, never()).ask(any());
    }

    private static DialogContext context(boolean freeText) {
        DialogNode greeting = new DialogNode(
                "Hallo",
                null,
                null,
                freeText,
                List.of(
                        new DialogOption("Tschuess", null, null, "bye", null),
                        new DialogOption("Belohnung abholen", null, "reward", "reward", QUEST_DONE)),
                null,
                null);
        DialogNode reward = new DialogNode("Bitte", null, null, null, null, REWARD, null);
        return DialogContext.builder()
                .dialogLease(
                        WLease.builder().leaseId("lease").leaseData(Map.of()).build())
                .activeSituation(new Situation(
                        null, 0, null, null, null, Map.of("greeting", greeting, "reward", reward), null, null))
                .currentNodeId("greeting")
                .npcTitle("Arn")
                .build();
    }
}
