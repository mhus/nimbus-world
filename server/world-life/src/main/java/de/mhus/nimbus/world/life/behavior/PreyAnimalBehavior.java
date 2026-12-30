package de.mhus.nimbus.world.life.behavior;

import de.mhus.nimbus.world.life.config.WorldLifeSettings;
import de.mhus.nimbus.world.life.movement.BlockBasedMovement;
import org.springframework.stereotype.Component;

/** Animals that roam around on land and do not go into the water. */
@Component
public class PreyAnimalBehavior extends RoamingBehavior {

    public PreyAnimalBehavior(BlockBasedMovement movement, WorldLifeSettings properties) {
        super(movement, properties);
    }

    @Override
    public String getBehaviorType() {
        return "PreyAnimalBehavior";
    }
}
