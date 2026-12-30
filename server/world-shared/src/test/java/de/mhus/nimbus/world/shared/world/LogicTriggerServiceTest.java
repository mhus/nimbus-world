package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Defeat;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Place;
import de.mhus.nimbus.world.shared.world.LogicTriggerService.Trigger;
import java.util.List;
import org.junit.jupiter.api.Test;

class LogicTriggerServiceTest {

    private static final String WORLD = "earth:town";
    private static final String INSTANCE = "earth:town::abc";
    private static final List<String> COUNT = List.of("state.hunt.count = state.hunt.count + 1");
    private static final Place CAVE = new Place(100, 60.0, 0, 5);

    private final WAnythingService anythingService = mock(WAnythingService.class);
    private final LogicEditService logicEditService = mock(LogicEditService.class);
    private final LogicTriggerService service = new LogicTriggerService(anythingService, logicEditService);

    @Test
    void aPlaceIsEnteredOnTheWayIntoIt() {
        store(trigger(CAVE, null, null));

        assertThat(enter(at(90, 60), at(98, 60))).hasSize(1);
        assertThat(enter(at(98, 60), at(101, 60))).as("was inside").isEmpty();
        assertThat(enter(at(98, 60), at(90, 60))).as("leaves").isEmpty();
        assertThat(enter(at(90, 70), at(98, 70))).as("above").isEmpty();
        assertThat(enter(at(85, 60), at(115, 60))).as("runs through").hasSize(1);
        assertThat(enter(at(0, 60), at(200, 60))).as("teleport over it").isEmpty();
        assertThat(enter(at(0, 60), at(100, 60))).as("teleport into it").hasSize(1);
        verify(anythingService, times(1)).findByWorldIdAndCollectionAndEnabled(any(), any(), any(Boolean.class));
    }

    @Test
    void aTriggerBelongsToItsEpochs() {
        store(trigger(CAVE, null, List.of(1)));

        assertThat(enter(at(90, 60), at(98, 60))).isEmpty();
    }

    @Test
    void entitiesAreDefeatedByNameGroupOrModel() {
        assertThat(defeated(new Defeat("wolf_1", null))).isTrue();
        assertThat(defeated(new Defeat("wolf", null))).isTrue();
        assertThat(defeated(new Defeat("wol", null))).isFalse();
        assertThat(defeated(new Defeat(null, "wolf"))).isTrue();
        assertThat(defeated(new Defeat(null, "fox"))).isFalse();
        assertThat(defeated(new Defeat("wolf_1", "fox"))).isFalse();
    }

    @Test
    void aTriggerThatCannotWorkIsRejected() {
        assertInvalid(new Trigger("t", null, null, null, null, COUNT, null), "place or a defeat");
        assertInvalid(new Trigger("t", null, CAVE, null, null, List.of("state.count = 1"), null), "state.package.name");
        assertInvalid(new Trigger("t", null, CAVE, null, null, List.of("state.a.b = = 1"), null), "Invalid expression");
        assertInvalid(trigger(CAVE, null, null), "no default value");

        when(logicEditService.listStates(WORLD, null))
                .thenReturn(List.of(new LogicEditService.State("hunt.count", 0L, null, null)));
        Trigger valid = trigger(CAVE, null, null);
        assertThat(service.save(INSTANCE, valid)).isEqualTo(valid);
        verify(anythingService).put(WORLD, "logic-triggers", "t", "t", null, "trigger", valid);
    }

    private boolean defeated(Defeat defeat) {
        store(trigger(null, defeat, null));
        WEntity wolf = WEntity.builder().name("wolf_1").modelId("wolf").build();
        return !new LogicTriggerService(anythingService, logicEditService)
                .findDefeated(INSTANCE, 0, wolf)
                .isEmpty();
    }

    private List<Trigger> enter(Vector3 from, Vector3 to) {
        return service.findEntered(INSTANCE, 0, from, to);
    }

    private void store(Trigger trigger) {
        when(anythingService.findByWorldIdAndCollectionAndEnabled(WORLD, "logic-triggers", true))
                .thenReturn(List.of(WAnything.builder().data(trigger).build()));
    }

    private void assertInvalid(Trigger trigger, String message) {
        assertThatThrownBy(() -> service.save(WORLD, trigger))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    private static Trigger trigger(Place place, Defeat defeat, List<Integer> epoches) {
        return new Trigger("t", null, place, defeat, null, COUNT, epoches);
    }

    private static Vector3 at(double x, double y) {
        return Vector3.builder().x(x).y(y).z(0).build();
    }
}
