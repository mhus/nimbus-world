package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.world.LogicTriggerService;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Place;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Trigger;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlaceTriggerHandlerTest {

    private static final String INSTANCE = "earth:town::abc";
    private static final Trigger CAVE = new Trigger(
            "cave",
            null,
            new Place(10, null, 0, 3),
            null,
            "state.hunt.stage == 'open'",
            List.of("state.hunt.stage = 'found'"),
            null);

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class);
    private final LogicTriggerService triggerService = mock(LogicTriggerService.class);
    private final WorldClientService worldClientService = mock(WorldClientService.class);
    private final PlayerSession session = mock(PlayerSession.class);
    private final AdventureData data = new AdventureData();
    private final PlaceTriggerHandler handler = new PlaceTriggerHandler(gameplay);

    @BeforeEach
    void setUp() {
        when(gameplay.getLogicTriggerService()).thenReturn(triggerService);
        when(gameplay.getWorldClientService()).thenReturn(worldClientService);
        when(session.getWorldId()).thenReturn(WorldId.unchecked(INSTANCE));
        when(session.getSessionId()).thenReturn("s1");
        when(triggerService.findEntered(eq(INSTANCE), anyInt(), any(), any()))
                .thenAnswer(call ->
                        CAVE.place().isEntered(call.getArgument(2), call.getArgument(3)) ? List.of(CAVE) : List.of());
    }

    @Test
    void enteringAPlaceChangesTheStateOnce() {
        moveTo(0);
        moveTo(5);
        moveTo(9);
        moveTo(9);
        moveTo(11);

        verify(worldClientService, times(1)).sendLogicEvent(INSTANCE, CAVE.condition(), CAVE.logic(), "session:s1");
    }

    @Test
    void whoLogsInAtThePlaceHasNotEnteredIt() {
        moveTo(10);
        moveTo(11);

        verifyNoInteractions(worldClientService);
    }

    private void moveTo(double x) {
        when(session.getLastPosition())
                .thenReturn(Vector3.builder().x(x).y(60).z(0).build());
        handler.checkPlaces(session, data);
    }
}
