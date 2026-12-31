package de.mhus.nimbus.world.control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.PlayerInfo;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.access.AccessService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WorldInstanceType;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TeleportWorldServiceTest {

    private static final WorldId MAIN = WorldId.unchecked("ymir:Mist");
    private static final WorldId ZONE = WorldId.unchecked("ymir:Mist:cave");
    private static final WorldId INSTANCE = WorldId.unchecked("ymir:Mist::abc");
    private static final WorldId IN_ZONE = WorldId.unchecked("ymir:Mist:cave:abc");
    private static final WorldId ELSEWHERE = WorldId.unchecked("ymir:Town::xyz");

    @Mock
    private WWorldInstanceService instanceService;

    @Mock
    private RCharacterService characterService;

    @Mock
    private AccessService accessService;

    @InjectMocks
    private TeleportWorldService service;

    private final PlayerId player = PlayerId.of("@me:hero").orElseThrow();
    private final WWorld world =
            WWorld.builder().instanceType(WorldInstanceType.PRIVATE).build();
    private final WWorldInstance instance = WWorldInstance.builder()
            .instanceId(INSTANCE.getId())
            .worldId(MAIN.getId())
            .build();

    @BeforeEach
    void setUp() {
        lenient()
                .when(instanceService.findByInstanceIdWithValidation(INSTANCE.getId()))
                .thenReturn(Optional.of(instance));
        lenient()
                .when(instanceService.findByInstanceIdWithValidation(IN_ZONE.getId()))
                .thenReturn(Optional.of(instance));
    }

    @Test
    void theInstanceStaysTheSameInAZone() {
        assertThat(service.enter(INSTANCE, ZONE, world, player, "PLAYER")).isEqualTo(IN_ZONE);

        verify(instanceService).addActivePlayerAtomic(INSTANCE.getId(), player.getId());
        verify(instanceService, never()).createInstanceForPlayer(any(), any(), any(), any());
        verify(accessService).notifyWorldActive(IN_ZONE.getId());
    }

    @Test
    void theWayBackLeadsToTheSameInstance() {
        assertThat(service.enter(IN_ZONE, INSTANCE, world, player, "PLAYER")).isEqualTo(INSTANCE);
    }

    @Test
    void anEditorStaysInTheEpoch() {
        assertThat(service.enter(WorldId.unchecked("ymir:Mist::e-2"), ZONE, world, player, "EDITOR"))
                .isEqualTo(WorldId.unchecked("ymir:Mist:cave:e-2"));

        verify(instanceService, never()).addActivePlayerAtomic(any(), any());
    }

    @Test
    void theWayBackFromAnotherWorldNeedsAccess() {
        when(accessService.mayEnter(instance, player.getId(), world)).thenReturn(true);

        assertThat(service.enter(ELSEWHERE, INSTANCE, world, player, "PLAYER")).isEqualTo(INSTANCE);
    }

    @Test
    void anotherWorldGetsAnInstanceOfItsOwn() {
        when(characterService.getCharacter(any(), any(), any()))
                .thenReturn(Optional.of(
                        RCharacter.builder().publicData(new PlayerInfo()).build()));
        when(instanceService.createInstanceForPlayer(eq(ZONE.getId()), any(), any(), any()))
                .thenReturn(instance);

        assertThat(service.enter(ELSEWHERE, ZONE, world, player, "PLAYER")).isEqualTo(IN_ZONE);
    }
}
