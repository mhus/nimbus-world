package de.mhus.nimbus.world.life.behavior;

import de.mhus.nimbus.world.life.config.WorldLifeSettings;
import de.mhus.nimbus.world.life.movement.WaterBasedMovement;
import org.springframework.stereotype.Component;

/** Animals that roam around in the water and do not leave it, e.g. fish. */
@Component
public class WaterAnimalBehavior extends RoamingBehavior {

    public WaterAnimalBehavior(WaterBasedMovement movement, WorldLifeSettings properties) {
        super(movement, properties);
    }

    @Override
    public String getBehaviorType() {
        return "WaterAnimalBehavior";
    }
}
