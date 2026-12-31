package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Builds twigs that hang down from the lower side of the foliage, e.g. of a willow. Without foliage they hang from the
 * branches, e.g. lichens of a dead tree. They end above the ground. The cursor is not moved.
 *
 * Parameters, 'length' can also be a range of lengthFrom and lengthTo:
 * - blockType (String) or blockTypes (List): block types with the shape FROND
 * - density (default 0.5): part of the lower side or of the branches with a twig
 * - length (default 3)
 * - width (default 0.4): of each half
 * - clearance (default 1): distance to the ground
 */
@Component
public class StrandsModelPartBuilder implements ModelPartBuilder {

    private static final double START_RISE = Math.toRadians(-60);
    private static final double END_RISE = Math.toRadians(-90);

    @Override
    public String name() {
        return "strands";
    }

    @Override
    public void buildPart(ModelBuilderContext context, ResolvedStep step) throws ModelBuilderException {
        List<Vec3> places = context.getEaves().isEmpty() ? context.getBoughs() : context.getEaves();
        if (places.isEmpty()) {
            throw new ModelBuilderException("strands: add a step with foliage or branches before");
        }
        List<EditBlockPainter> painters = context.createPainters(step);
        Frond frond = new Frond(step.getDouble("width", 0.4), 0);
        double density = step.getDouble("density", 0.5);
        double lowest = context.getStartY() + step.getDouble("clearance", 1);
        for (Vec3 place : places) {
            if (context.getRandom().nextDouble() >= density) {
                continue;
            }
            double length = Math.min(context.randomDouble(step, "length", 3), place.y() - lowest);
            if (length < 1) {
                continue;
            }
            Vec3 outward = place.minus(context.top());
            double heading = Math.atan2(outward.z(), outward.x());
            frond.paint(context, painters, Limb.grow(place, heading, START_RISE, END_RISE, length), heading);
        }
    }
}
