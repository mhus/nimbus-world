package de.mhus.nimbus.world.life.behavior;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;

import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.Rotation;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.config.WorldLifeSettings;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.movement.BlockBasedMovement;
import de.mhus.nimbus.world.life.movement.WaterBasedMovement;
import de.mhus.nimbus.world.shared.world.TerrainService;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** For x below 0 is land with a height of 61, the water beside it has a height of 55. */
@ExtendWith(MockitoExtension.class)
class RoamingBehaviorTest {

    private static final WorldId WORLD = WorldId.unchecked("earth:town");

    @Mock
    private TerrainService terrain;

    @Mock
    private WorldLifeSettings settings;

    @BeforeEach
    void setUp() {
        lenient()
                .when(terrain.getWaterPosition(any(), anyInt(), anyInt(), anyInt()))
                .thenAnswer(call -> call.<Integer>getArgument(1) < 0 ? -1 : 55);
        lenient()
                .when(terrain.getGroundHeight(any(), anyInt(), anyInt(), anyInt(), anyBoolean(), anyInt()))
                .thenAnswer(call -> call.<Integer>getArgument(1) < 0 ? 61 : -1);
    }

    @Test
    void fishStayInTheWater() {
        assertRoams(new WaterAnimalBehavior(new WaterBasedMovement(terrain), settings), 1, 55);
    }

    @Test
    void otherAnimalsStayOnLand() {
        assertRoams(new PreyAnimalBehavior(new BlockBasedMovement(terrain), settings), -1, 61);
    }

    @Test
    void doesNotMoveWhereItCanNotLive() {
        var behavior = new WaterAnimalBehavior(new WaterBasedMovement(terrain), settings);
        WEntity fish = animal(-5);

        assertThat(behavior.update(fish, new SimulationState(fish), 100_000, WORLD, 0))
                .isNull();
    }

    @Test
    void movesFromItsPositionWithoutJumpsAndRestsAtTheEnd() {
        var behavior = new PreyAnimalBehavior(new BlockBasedMovement(terrain), settings);
        WEntity deer = animal(-500);
        deer.setRotation(Rotation.builder().y(17).build());

        var waypoints = behavior.update(deer, new SimulationState(deer), 100_000, WORLD, 0)
                .getWaypoints();

        assertThat(waypoints).hasSize(9);
        assertThat(waypoints.getFirst().getTimestamp()).isEqualTo(100_000);
        assertThat(waypoints.getFirst().getTarget().getX()).isEqualTo(-500);
        assertThat(waypoints.getFirst().getRotation().getY()).isEqualTo(17);
        assertThat(waypoints.get(1).getTarget()).isEqualTo(waypoints.getFirst().getTarget());
        for (int i = 1; i < waypoints.size(); i++) {
            Vector3 from = waypoints.get(i - 1).getTarget();
            Vector3 to = waypoints.get(i).getTarget();
            double seconds =
                    (waypoints.get(i).getTimestamp() - waypoints.get(i - 1).getTimestamp()) / 1000.0;
            double way = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
            assertThat(seconds).isPositive();
            boolean moving = i > 1 && i < 7;
            assertThat(way / seconds).isCloseTo(moving ? 2.0 : 0.0, within(0.01));
        }
        assertThat(waypoints.getLast().getPose()).isEqualTo(ENTITY_POSES.IDLE);
    }

    /** Starts at the shore, some directions lead away from it. */
    private static void assertRoams(EntityBehavior behavior, double x, double height) {
        int moved = 0;
        for (int i = 0; i < 100; i++) {
            WEntity animal = animal(x);
            var pathway = behavior.update(animal, new SimulationState(animal), 100_000, WORLD, 0);
            if (pathway != null) {
                moved++;
                assertThat(pathway.getWaypoints()).allSatisfy(waypoint -> {
                    assertThat(waypoint.getTarget().getY()).isEqualTo(height);
                    assertThat(waypoint.getTarget().getX() < 0).isEqualTo(x < 0);
                });
            }
        }
        assertThat(moved).isGreaterThan(20);
    }

    private static WEntity animal(double x) {
        return WEntity.builder()
                .name("animal")
                .position(Vector3.builder().x(x).y(0).z(0).build())
                .server(Map.of("roam_radius", "30"))
                .speed(2.0)
                .build();
    }
}
