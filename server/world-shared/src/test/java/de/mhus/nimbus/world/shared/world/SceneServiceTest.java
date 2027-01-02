package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.SceneService.Action;
import de.mhus.nimbus.world.shared.world.SceneService.Place;
import de.mhus.nimbus.world.shared.world.SceneService.Scene;
import de.mhus.nimbus.world.shared.world.SceneService.Step;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SceneServiceTest {

    private static final String WORLD = "earth:town";

    private final WAnythingService anythingService = mock(WAnythingService.class);
    private final WEntityService entityService = mock(WEntityService.class);
    private final SceneService service = new SceneService(anythingService, entityService);

    @BeforeEach
    void setUp() {
        when(entityService.findByWorldId(any(WorldId.class)))
                .thenReturn(List.of(WEntity.builder().name("mira").build()));
    }

    @Test
    void belongsToTheWorldOfAnInstance() {
        Scene scene = scene(Step.builder().actor("mira").action(Action.SAY).text("Hi"));

        assertThat(service.save("earth:town::abc", scene)).isEqualTo(scene);

        verify(anythingService).put(WORLD, "scenes", "arrival", "arrival", null, "scene", scene);
    }

    @Test
    void whatCannotBePlayedIsRejected() {
        assertInvalid(Step.builder().actor("mira"), "Step 1: An action is missing");
        assertInvalid(Step.builder().actor("ghost").action(Action.SAY).text("Boo"), "no entity ghost");
        assertInvalid(Step.builder().action(Action.SAY).text("Boo"), "name of an entity");
        assertInvalid(Step.builder().actor("mira").action(Action.SAY), "needs a text");
        assertInvalid(Step.builder().actor("mira").action(Action.WALK), "place to go to");
        assertInvalid(
                Step.builder()
                        .actor("mira")
                        .action(Action.WALK)
                        .to(new Place(1, null, 1))
                        .speed(0.0),
                "speed");
        assertInvalid(Step.builder().actor("mira").action(Action.POSE), "needs a pose");
        assertInvalid(Step.builder().actor("mira").action(Action.TURN), "lookAt or yaw");
        assertInvalid(Step.builder().actor("mira").action(Action.TURN).lookAt("ghost"), "no entity ghost");
        assertInvalid(Step.builder().action(Action.CAMERA).lookAt("mira"), "place to look from");
        assertInvalid(
                Step.builder().action(Action.CAMERA).to(new Place(1, null, 1)).lookAt("mira"), "height");
        assertInvalid(Step.builder().action(Action.CAMERA).to(new Place(1, 70.0, 1)), "lookAt or yaw");
        assertInvalid(Step.builder().action(Action.CAMERA).actor("mira"), "no actor");
        assertInvalid(Step.builder().action(Action.WAIT), "needs seconds");
        assertInvalid(Step.builder().action(Action.WAIT).seconds(600.0), "at most");
        assertThatThrownBy(() -> service.save(WORLD, new Scene("empty", null, List.of())))
                .hasMessageContaining("steps");
    }

    @Test
    void isReadFromStoredData() {
        when(anythingService.findByWorldIdAndCollectionAndName(WORLD, "scenes", "arrival"))
                .thenReturn(java.util.Optional.of(WAnything.builder()
                        .data(Map.of(
                                "name",
                                "arrival",
                                "steps",
                                List.of(Map.of("actor", "mira", "action", "POSE", "pose", "WAVE", "together", true))))
                        .build()));

        Scene scene = service.find("earth:town::abc", "arrival").orElseThrow();

        assertThat(scene.steps()).singleElement().satisfies(step -> {
            assertThat(step.pose()).isEqualTo(ENTITY_POSES.WAVE);
            assertThat(step.isTogether()).isTrue();
        });
    }

    private void assertInvalid(Step.StepBuilder step, String message) {
        assertThatThrownBy(() -> service.save(WORLD, scene(step)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    private static Scene scene(Step.StepBuilder step) {
        return new Scene("arrival", null, List.of(step.build()));
    }
}
