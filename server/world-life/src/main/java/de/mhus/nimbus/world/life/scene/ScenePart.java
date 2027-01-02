package de.mhus.nimbus.world.life.scene;

import de.mhus.nimbus.generated.types.EntityPathway;
import java.util.List;

/**
 * What one entity does in a scene. The pathway has all of its movements and poses, it ends with the scene.
 *
 * @param endsAt time in milliseconds, until then the entity does nothing else
 */
public record ScenePart(EntityPathway pathway, List<Line> lines, long endsAt) {

    public String actor() {
        return pathway.getEntityId();
    }

    /** @param at time in milliseconds */
    public record Line(long at, String text, double seconds) {}
}
