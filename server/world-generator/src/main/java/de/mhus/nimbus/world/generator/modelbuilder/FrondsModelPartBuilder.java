package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Builds long leaves in rings around the trunk, e.g. the crown of a palm or the branches of a conifer. Without a
 * trunk they start at the cursor, e.g. for a fern. The cursor is not moved.
 *
 * Parameters, 'count', 'length', 'rise' and 'endRise' can also be ranges like countFrom and countTo:
 * - blockType (String) or blockTypes (List): block types with the shape FROND
 * - rings (int, default 1)
 * - count (int, default 8): fronds of a ring
 * - start (default 1), end (default 1): part of the trunk with the rings, 0 is the ground and 1 the top
 * - length (default 4): in the lowest ring
 * - topLength (default like length): in the highest ring
 * - rise (default 30), endRise (default -40): angle above the horizon in degrees at the start and at the tip
 * - width (default 0.7): of each half of a leaf
 * - sag (default 0.4): how far the halves hang down for each block of their width
 */
@Component
public class FrondsModelPartBuilder implements ModelPartBuilder {

    private static final double UNEVENNESS = 0.25;

    @Override
    public String name() {
        return "fronds";
    }

    @Override
    public void buildPart(ModelBuilderContext context, ResolvedStep step) throws ModelBuilderException {
        List<EditBlockPainter> painters = context.createPainters(step);
        Frond frond = new Frond(step.getDouble("width", 0.7), step.getDouble("sag", 0.4));
        int rings = Math.max(1, step.getInt("rings", 1));
        double start = step.getDouble("start", 1);
        double end = step.getDouble("end", 1);
        double heading = context.getRandom().nextDouble() * 2 * Math.PI;
        for (int ring = 0; ring < rings; ring++) {
            double progress = rings == 1 ? 0 : ring / (rings - 1.0);
            Vec3 origin = context.getStem().isEmpty()
                    ? context.cursorBase()
                    : BranchesModelPartBuilder.onStem(context, start + (end - start) * progress);
            int count = Math.max(1, context.randomInt(step, "count", 8));
            double angle = 2 * Math.PI / count;
            for (int index = 0; index < count; index++) {
                double direction = heading
                        + ring * BranchesModelPartBuilder.GOLDEN_ANGLE
                        + angle * (index + UNEVENNESS * (context.getRandom().nextDouble() * 2 - 1));
                double length = context.randomDouble(step, "length", 4);
                length += (step.getDouble("topLength", length) - length) * progress;
                double rise = Math.toRadians(context.randomDouble(step, "rise", 30));
                double endRise = Math.toRadians(context.randomDouble(step, "endRise", -40));
                frond.paint(context, painters, Limb.grow(origin, direction, rise, endRise, length), direction);
            }
        }
    }
}
