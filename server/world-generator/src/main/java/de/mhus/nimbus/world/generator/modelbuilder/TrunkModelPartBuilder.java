package de.mhus.nimbus.world.generator.modelbuilder;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Builds a round trunk that may lean and bend. The cursor moves to its top, branches and leaves can start at it.
 *
 * Parameters, 'height' can also be a range of heightFrom and heightTo:
 * - blockType (String, required): block type with the shape CYLINDER
 * - height (default 6)
 * - radius (default 0.4): at the ground
 * - tipRadius (default 0.15): at the top
 * - flare (default 0): additional radius where it comes out of the ground
 * - blunt (boolean, default false): keeps its radius until shortly before the top, e.g. for a cactus
 * - lean (default 0): how far the top is off the base at most
 * - bend (default 0): how far it swings to the side on its way at most
 * - gnarl (default 0): how far sudden bends are off this way, 0.3 for an old tree
 */
@Component
public class TrunkModelPartBuilder implements ModelPartBuilder {

    /** Reaches into the ground, which may be lower next to it. */
    private static final double SINK = 1;

    private static final double FLARE_HEIGHT = 0.7;
    private static final double BLUNT_END = 0.4;

    @Override
    public String name() {
        return "trunk";
    }

    @Override
    public void buildPart(ModelBuilderContext context, ResolvedStep step) throws ModelBuilderException {
        double height = context.randomDouble(step, "height", 6);
        if (height < 1) {
            throw new ModelBuilderException("trunk: height must be >= 1, got: " + height);
        }
        double radius = context.randomDouble(step, "radius", 0.4);
        double tipRadius = step.getDouble("tipRadius", 0.15);
        double flare = step.getDouble("flare", 0);
        boolean blunt = Boolean.parseBoolean(step.getString("blunt", "false"));
        double heading = context.getRandom().nextDouble() * 2 * Math.PI;
        Vec3 lean = Vec3.direction(heading, 0)
                .times(step.getDouble("lean", 0) * context.getRandom().nextDouble());
        Vec3 bend = Vec3.direction(heading + Math.PI / 2, 0)
                .times(step.getDouble("bend", 0) * context.getRandom().nextDouble());

        Vec3 base = context.cursorBase();
        List<Limb.Node> nodes = new ArrayList<>();
        int steps = (int) Math.round((height + SINK) / Limb.STEP);
        for (int index = 0; index <= steps; index++) {
            double y = Math.min(height, index * Limb.STEP - SINK);
            double progress = Math.max(0, y) / height;
            Vec3 position = base.plus(Vec3.UP.times(y))
                    .plus(lean.times(progress * progress))
                    .plus(bend.times(Math.sin(progress * Math.PI)));
            double narrowing = blunt ? bluntness(height - y) : progress;
            nodes.add(new Limb.Node(
                    position,
                    radius + (tipRadius - radius) * narrowing + flare * Math.exp(-Math.max(0, y) / FLARE_HEIGHT)));
        }
        nodes = Limb.gnarl(nodes, step.getDouble("gnarl", 0), false, context.getRandom());
        Limb.paint(context, context.createPainter(step.getString("blockType")), nodes);
        context.setStem(
                nodes.stream().filter(node -> node.position().y() >= base.y()).toList());
        context.setPosition(context.top().toPosition());
    }

    /** From 0 to 1 for a rounded end. */
    static double bluntness(double toEnd) {
        double inside = Math.clamp(1 - toEnd / BLUNT_END, 0, 1);
        return 1 - Math.sqrt(1 - inside * inside);
    }
}
