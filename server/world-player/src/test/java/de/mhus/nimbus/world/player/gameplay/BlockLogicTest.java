package de.mhus.nimbus.world.player.gameplay;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.world.LogicConditionService;
import de.mhus.nimbus.world.shared.world.WChunkService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Blocks that do nothing but change states of the Logic Machine, e.g. a pile of wood to light. */
@ExtendWith(MockitoExtension.class)
class BlockLogicTest {

    private static final WorldId WORLD = WorldId.of("ymir:Mist::abc").orElseThrow();
    private static final String LIGHT = "state.beacon.burns = true";

    @Mock
    private WChunkService chunkService;

    @Mock
    private WorldClientService worldClientService;

    @Mock
    private LogicConditionService logicConditionService;

    @Mock
    private PlayerSession session;

    @InjectMocks
    private AdventureGameplay gameplay;

    @BeforeEach
    void setUp() {
        lenient().when(session.getWorldId()).thenReturn(WORLD);
        lenient().when(session.getSessionId()).thenReturn("s1");
    }

    @Test
    void aBlockWithoutActionChangesTheState() {
        use(Map.of("logic", LIGHT));

        verify(worldClientService).sendLogicEvent(eq(WORLD.getId()), eq(List.of(LIGHT)), anyString());
    }

    @Test
    void theConditionCountsWithoutActionToo() {
        when(logicConditionService.checkCondition(WORLD.getId(), "state.beacon.dry == true"))
                .thenReturn(false);

        use(Map.of("logic", LIGHT, "condition", "state.beacon.dry == true"));

        verify(worldClientService, never()).sendLogicEvent(any(), any(), any());
    }

    private void use(Map<String, String> serverInfo) {
        when(chunkService.getServerInfo(WORLD, 1, 70, 2, 0)).thenReturn(Optional.of(serverInfo));
        gameplay.onBlockInteraction(session, 1, 70, 2, null, null, "interact", null, null);
    }
}
