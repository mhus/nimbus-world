package de.mhus.nimbus.world.life.scene;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.movement.DirectWalk;
import de.mhus.nimbus.world.shared.world.SceneService.Action;
import de.mhus.nimbus.world.shared.world.SceneService.Place;
import de.mhus.nimbus.world.shared.world.SceneService.Scene;
import de.mhus.nimbus.world.shared.world.SceneService.Step;
import de.mhus.nimbus.world.shared.world.TerrainService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ScenePlannerTest {

    private static final WorldId WORLD = WorldId.unchecked("earth:town::abc");
    private static final long NOW = 100_000;

    private final TerrainService terrainService = mock(TerrainService.class);
    private final ScenePlanner planner = new ScenePlanner(new DirectWalk(terrainService));
    private final Map<String, Waypoint> present = Map.of("mira", at(0, 0), "lene", at(10, 0));

    @BeforeEach
    void setUp() {
        when(terrainService.getGroundHeight(any(), anyInt(), anyInt(), anyInt(), anyBoolean(), anyInt()))
                .thenReturn(64);
    }

    @Test
    void stepsFollowEachOtherAcrossTheActors() {
        List<ScenePart> parts = plan(
                Step.builder()
                        .actor("mira")
                        .action(Action.WALK)
                        .to(new Place(0, null, 10))
                        .speed(2.0),
                Step.builder().actor("lene").action(Action.SAY).text("Ships!").seconds(4.0),
                Step.builder().action(Action.WAIT).seconds(1.0),
                Step.builder().actor("mira").action(Action.SAY).text("I see").seconds(3.0));

        ScenePart mira = parts.get(0);
        ScenePart lene = parts.get(1);
        // 0.3 s to turn and 10 blocks
        assertThat(lene.lines().getFirst().at()).isEqualTo(NOW + 5_300);
        assertThat(mira.lines().getFirst().at()).isEqualTo(NOW + 10_300);
        assertThat(parts).allSatisfy(part -> {
            assertThat(part.endsAt()).isEqualTo(NOW + 13_300);
            assertThat(part.pathway().getWaypoints().getLast().getTimestamp()).isEqualTo(part.endsAt());
            assertThat(part.pathway().getWaypoints().getLast().getPose()).isEqualTo(ENTITY_POSES.IDLE);
            assertThat(part.pathway().getWaypoints())
                    .isSortedAccordingTo((a, b) -> Long.compare(a.getTimestamp(), b.getTimestamp()));
        });
        assertThat(mira.pathway().getWaypoints().getLast().getTarget().getZ()).isEqualTo(10);
    }

    @Test
    void togetherBeginsWithTheStepBeforeAndTheLongerOneCounts() {
        ScenePart mira = plan(
                        Step.builder()
                                .actor("mira")
                                .action(Action.POSE)
                                .pose(ENTITY_POSES.WAVE)
                                .seconds(2.0),
                        Step.builder()
                                .actor("mira")
                                .action(Action.SAY)
                                .text("Here!")
                                .seconds(5.0)
                                .together(true),
                        Step.builder().actor("mira").action(Action.TURN).lookAt("lene"))
                .getFirst();

        assertThat(mira.lines().getFirst().at()).isEqualTo(NOW);
        assertThat(mira.endsAt()).isEqualTo(NOW + 5_500);
        assertThat(mira.pathway().getWaypoints())
                .filteredOn(waypoint -> waypoint.getPose() == ENTITY_POSES.WAVE)
                .extracting(Waypoint::getTimestamp)
                .containsExactly(NOW, NOW + 2_000);
        assertThat(mira.pathway().getWaypoints().getLast().getRotation().getY()).isCloseTo(90, within(0.01));
    }

    @Test
    void whoIsNotThereIsLeftOut() {
        List<ScenePart> parts = plan(
                Step.builder().actor("ghost").action(Action.SAY).text("Boo").seconds(3.0),
                Step.builder().actor("mira").action(Action.SAY).text("Who is there?"));

        assertThat(parts).singleElement().satisfies(part -> {
            assertThat(part.actor()).isEqualTo("mira");
            assertThat(part.lines().getFirst().at()).isEqualTo(NOW + 3_000);
        });
        assertThat(plan(Step.builder().actor("ghost").action(Action.SAY).text("Boo")))
                .isEmpty();
    }

    @Test
    void theCameraKeepsNobodyWaiting() {
        ScenePlanner.Plan plan = planFor(
                Step.builder().action(Action.CAMERA).to(new Place(5, 70.0, 5)).lookAt("mira"),
                Step.builder().actor("mira").action(Action.SAY).text("Look!").seconds(3.0),
                Step.builder()
                        .action(Action.CAMERA)
                        .to(new Place(9, 70.0, 5))
                        .yaw(180.0)
                        .seconds(4.0)
                        .together(true),
                Step.builder().actor("mira").action(Action.SAY).text("There!").seconds(2.0),
                Step.builder().action(Action.CAMERA).seconds(1.0));

        assertThat(plan.parts().getFirst().lines())
                .extracting(ScenePart.Line::at)
                .containsExactly(NOW, NOW + 3_000);
        assertThat(plan.shots()).extracting(SceneCamera.Shot::at).containsExactly(0L, 0L, 5_000L);
        assertThat(plan.shots().getLast().x()).isNull();
        assertThat(plan.seconds()).as("the camera has to get back").isEqualTo(6);
    }

    @Test
    void followsTheGroundButDoesNotClimbWalls() {
        when(terrainService.getGroundHeight(any(), anyInt(), anyInt(), anyInt(), anyBoolean(), anyInt()))
                .thenAnswer(call -> switch ((int) call.getArgument(2)) {
                    case 1, 2 -> 65;
                    case 3 -> 80;
                    default -> -1;
                });

        ScenePart mira = plan(Step.builder().actor("mira").action(Action.WALK).to(new Place(0, 64.0, 5)))
                .getFirst();

        assertThat(mira.pathway().getWaypoints())
                .filteredOn(waypoint -> waypoint.getTarget().getZ() > 0)
                .extracting(waypoint -> waypoint.getTarget().getY())
                .startsWith(65.0, 65.0, 65.0, 65.0, 64.0);
    }

    private List<ScenePart> plan(Step.StepBuilder... steps) {
        return planFor(steps).parts();
    }

    private ScenePlanner.Plan planFor(Step.StepBuilder... steps) {
        return planner.plan(
                new Scene(
                        "test",
                        null,
                        List.of(steps).stream().map(Step.StepBuilder::build).toList()),
                present,
                WORLD,
                0,
                NOW);
    }

    private static Waypoint at(double x, double z) {
        return Waypoint.builder()
                .timestamp(1)
                .target(Vector3.builder().x(x).y(64).z(z).build())
                .rotation(Rotation.builder().y(0).build())
                .pose(ENTITY_POSES.IDLE)
                .build();
    }
}
