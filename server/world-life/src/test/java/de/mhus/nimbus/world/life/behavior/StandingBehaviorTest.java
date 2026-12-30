package de.mhus.nimbus.world.life.behavior;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.shared.world.WEntity;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StandingBehaviorTest {

    @Test
    void staysAtItsPlaceAndLooksToItsDirection() {
        Vector3 home = Vector3.builder().x(1).y(64).z(2).build();
        WEntity miller = WEntity.builder()
                .name("miller")
                .position(Vector3.builder().x(5).y(64).z(5).build())
                .middlePoint(home)
                .server(Map.of("stand_yaw", "270"))
                .build();
        SimulationState state = new SimulationState(miller);
        StandingBehavior behavior = new StandingBehavior();

        var pathway = behavior.update(miller, state, 1000, WorldId.unchecked("earth:town"), 0);

        assertThat(pathway.getWaypoints()).hasSize(2).allSatisfy(waypoint -> {
            assertThat(waypoint.getTarget()).isEqualTo(home);
            assertThat(waypoint.getRotation().getY()).isEqualTo(270);
        });

        state.setCurrentPathway(pathway);
        state.updatePathwayEndTime();
        assertThat(behavior.update(miller, state, 2000, WorldId.unchecked("earth:town"), 0))
                .isNull();
    }
}
