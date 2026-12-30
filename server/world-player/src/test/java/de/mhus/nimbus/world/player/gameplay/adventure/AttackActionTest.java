package de.mhus.nimbus.world.player.gameplay.adventure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AttackActionTest {

    private final AdventureGameplay gameplay = mock(AdventureGameplay.class, RETURNS_DEEP_STUBS);
    private final PlayerSession session = mock(PlayerSession.class);

    @BeforeEach
    void setUp() {
        when(session.getWorldId()).thenReturn(WorldId.unchecked("r1:w1::i-a"));
        when(session.getGameplayData()).thenReturn(new AdventureData());
        when(gameplay.isAttackAllowed(session, "fox")).thenReturn(true);
        when(gameplay.getItemWear(any(), anyDouble())).thenReturn(0.01);
    }

    @Test
    void bareFistsDoNotWearOut() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn(AdventureGameplay.FIST_ITEM_ID);

        assertThat(new AttackAction(gameplay).handlePlayerAction(session, "fox", "attack", "key1", null, null))
                .isTrue();

        verify(gameplay, never()).applyConstitutionWear(any(), any(), any(), anyDouble(), any());
    }

    @Test
    void weaponsWearOut() {
        when(gameplay.resolveShortcutItemId(session, "key1", null)).thenReturn("iron_sword");

        assertThat(new AttackAction(gameplay).handlePlayerAction(session, "fox", "attack", "key1", null, null))
                .isTrue();

        verify(gameplay).applyConstitutionWear(eq(session), any(), eq("weapon"), eq(0.01), any());
    }
}
