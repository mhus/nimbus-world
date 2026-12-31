package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EpochServiceTest {

    private static final String WORLD = "earth:town";
    private static final String INSTANCE = "earth:town::abc";

    @Mock
    private WWorldService worldService;

    @Mock
    private WWorldInstanceService instanceService;

    @InjectMocks
    private EpochService service;

    private final WWorld world = new WWorld();
    private final WWorldInstance instance = WWorldInstance.builder()
            .instanceId(INSTANCE)
            .worldId(WORLD)
            .epoch(1)
            .build();

    @BeforeEach
    void setUp() {
        world.setEpoches(List.of(epoch(0, "base", "default"), epoch(1, "castle", "winter")));
        lenient().when(worldService.getByWorldId(WorldId.unchecked(WORLD))).thenReturn(Optional.of(world));
        lenient().when(worldService.updateWorld(any(), any())).thenAnswer(call -> {
            call.<Consumer<WWorld>>getArgument(1).accept(world);
            return Optional.of(world);
        });
        lenient().when(instanceService.findByInstanceIdWithValidation(INSTANCE)).thenReturn(Optional.of(instance));
        lenient()
                .when(instanceService.switchInstanceEpoch(eq(INSTANCE), anyInt()))
                .thenReturn(true);
    }

    @Test
    void aNewEpochGoesOnFromTheLastOne() {
        WEpochMeta created = service.define(WORLD, "siege", "Die Belagerung", "Enemies", null, null);

        assertThat(created.getEpoch()).isEqualTo(2);
        assertThat(created.getParentEpoch()).isEqualTo(1);
        assertThat(created.getWorldStatus()).isEqualTo("winter");
        assertThat(world.getEpoches()).extracting(WEpochMeta::getEpoch).containsExactly(0, 1, 2);
    }

    @Test
    void refusesAnEpochTwiceOrWithoutParent() {
        assertThatThrownBy(() -> service.define(WORLD, "castle", null, null, null, null))
                .hasMessageContaining("exists already");
        assertThatThrownBy(() -> service.define(WORLD, "siege", null, null, null, 7))
                .hasMessageContaining("Epoch 7 does not exist");
        verify(worldService, never()).updateWorld(any(), any());
    }

    @Test
    void theStoryOnlyGoesForward() {
        instance.setEpoch(0);
        assertThat(service.raise(INSTANCE, 1)).isTrue();

        instance.setEpoch(1);
        assertThat(service.raise(INSTANCE, 1)).isFalse();
        assertThat(service.raise(INSTANCE, 0)).isFalse();
        verify(instanceService).switchInstanceEpoch(INSTANCE, 1);
    }

    @Test
    void refusesUnknownEpochsAndEditors() {
        assertThatThrownBy(() -> service.raise(INSTANCE, 5)).hasMessageContaining("Epoch 5 does not exist");
        assertThatThrownBy(() -> service.raise("earth:town::e-0", 1)).hasMessageContaining("editor instance");
        assertThatThrownBy(() -> service.raise(WORLD, 1)).hasMessageContaining("Not an instance");
        verify(instanceService, never()).switchInstanceEpoch(anyString(), anyInt());
    }

    @Test
    void aSwitchConcernsOnlyItsInstance() {
        EpochSwitchMessage message = new EpochSwitchMessage(1, INSTANCE);

        assertThat(message.concerns(WorldId.unchecked(INSTANCE))).isTrue();
        assertThat(message.concerns(WorldId.unchecked("earth:town::other"))).isFalse();
        assertThat(message.concerns(WorldId.unchecked("earth:town::e-0"))).isFalse();
        assertThat(message.concerns(WorldId.unchecked(WORLD))).isFalse();
    }

    private static WEpochMeta epoch(int number, String name, String status) {
        return WEpochMeta.builder().epoch(number).name(name).worldStatus(status).build();
    }
}
