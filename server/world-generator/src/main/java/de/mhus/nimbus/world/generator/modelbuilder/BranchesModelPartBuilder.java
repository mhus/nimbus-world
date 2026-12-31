package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Builds branches around the trunk. Leaves can start at their ends. The cursor is not moved.
 *
 * Parameters, 'count', 'length', 'rise' and 'endRise' can also be ranges like countFrom and countTo:
 * - blockType (String, required): block type with the shape CYLINDER
 * - count (int, default 4)
 * - start (default 0.5), end (default 0.95): part of the trunk they start at, 0 is the ground and 1 the top
 * - length (default 3): of the lowest one
 * - topLength (default like length): of the highest one
 * - rise (default 30), endRise (default like rise): angle above the horizon in degrees at the trunk and at the end
 * - radius (default 0.2), tipRadius (default 0.06)
 * - blunt (boolean, default false): keeps its radius until shortly before the end
 * - forks (int, default 0): further branches that leave each one on its way
 * - gnarl (default 0): how far sudden bends are off the way of a branch, 0.3 for an old tree
 */
@Component
public class BranchesModelPartBuilder implements ModelPartBuilder {

    /** The angle between two leaves of many plants, no two of them grow above each other. */
    static final double GOLDEN_ANGLE = Math.PI * (3 - Math.sqrt(5));

    /** Points of a branch between two places where something can hang down. */
    private static final int BOUGH_DISTANCE = 6;

    private static final double FORK_START = 0.45;
    private static final double FORK_ANGLE = Math.toRadians(45);
    private static final double FORK_LENGTH = 0.65;

    @Override
    public String name() {
        return "branches";
    }

    @Override
    public void buildPart(ModelBuilderContext context, ResolvedStep step) throws ModelBuilderException {
        if (context.getStem().isEmpty()) {
            throw new ModelBuilderException("branches: there is no trunk, add a step with a trunk before");
        }
        EditBlockPainter painter = context.createPainter(step.getString("blockType"));
        int count = context.randomInt(step, "count", 4);
        double start = step.getDouble("start", 0.5);
        double end = step.getDouble("end", 0.95);
        double heading = context.getRandom().nextDouble() * 2 * Math.PI;
        for (int index = 0; index < count; index++) {
            double progress = count == 1 ? 0 : index / (count - 1.0);
            Vec3 origin = onStem(context, start + (end - start) * progress);
            double length = context.randomDouble(step, "length", 3);
            length += (step.getDouble("topLength", length) - length) * progress;
            grow(context, step, painter, origin, heading + index * GOLDEN_ANGLE, length, step.getInt("forks", 0));
        }
    }

    private static void grow(
            ModelBuilderContext context,
            ResolvedStep step,
            EditBlockPainter painter,
            Vec3 origin,
            double heading,
            double length,
            int forks) {
        double rise = context.randomDouble(step, "rise", 30);
        double endRise = context.randomDouble(step, "endRise", rise);
        List<Vec3> points = Limb.grow(origin, heading, Math.toRadians(rise), Math.toRadians(endRise), length);
        double radius = step.getDouble("radius", 0.2);
        double tipRadius = step.getDouble("tipRadius", 0.06);
        boolean blunt = Boolean.parseBoolean(step.getString("blunt", "false"));
        List<Limb.Node> nodes = new ArrayList<>(points.size());
        for (int index = 0; index < points.size(); index++) {
            double progress = index / (points.size() - 1.0);
            double narrowing = blunt ? TrunkModelPartBuilder.bluntness(length * (1 - progress)) : progress;
            nodes.add(new Limb.Node(points.get(index), radius + (tipRadius - radius) * narrowing));
        }
        nodes = Limb.gnarl(nodes, step.getDouble("gnarl", 0), true, context.getRandom());
        points = nodes.stream().map(Limb.Node::position).toList();
        Limb.paint(context, painter, nodes);
        context.getTips().add(points.getLast());
        for (int index = points.size() - 1; index > points.size() / 3; index -= BOUGH_DISTANCE) {
            context.getBoughs().add(points.get(index));
        }
        for (int fork = 0; fork < forks; fork++) {
            double side = fork % 2 == 0 ? FORK_ANGLE : -FORK_ANGLE;
            double place = FORK_START + 0.15 * fork;
            Vec3 start = points.get((int) (Math.min(0.9, place) * (points.size() - 1)));
            grow(context, step, painter, start, heading + side, length * FORK_LENGTH, 0);
        }
    }

    static Vec3 onStem(ModelBuilderContext context, double progress) {
        List<Limb.Node> stem = context.getStem();
        return stem.get((int) Math.round(Math.clamp(progress, 0, 1) * (stem.size() - 1)))
                .position();
    }
}
