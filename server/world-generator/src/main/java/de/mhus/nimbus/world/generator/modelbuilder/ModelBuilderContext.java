package de.mhus.nimbus.world.generator.modelbuilder;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.BlockDef;
import de.mhus.nimbus.world.generator.blocks.generator.EditBlockPainter;
import de.mhus.nimbus.world.generator.blocks.generator.LayerWriteTarget;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import lombok.Builder;
import lombok.Data;

/**
 * Context for model building operations.
 * Provides cursor management, block painting, and random number generation.
 * Writes blocks directly into LayerChunkData maps via LayerWriteTarget.
 */
@Data
@Builder
public class ModelBuilderContext {

    private WWorld world;
    private WLayer layer;
    private Vector3Int position;
    private EditBlockPainter painter;
    private Random random;
    private int blockCount;

    @Builder.Default
    private String group = null;

    @Builder.Default
    private boolean fillBlockLevel = false;

    private int startY;

    @Builder.Default
    private Integer level = null;

    @Builder.Default
    private Map<String, LayerChunkData> chunkDataMap = new HashMap<>();

    /** Positions that are painted already, or kept free on purpose. */
    @Builder.Default
    private Set<Vector3Int> occupied = new HashSet<>();

    /** Positions the model has to leave as they are, e.g. of the ground on a slope. */
    @Builder.Default
    private Predicate<Vector3Int> blocked = position -> false;

    /** The trunk from the ground to its top, empty if there is none. Branches and leaves start at it. */
    @Builder.Default
    private List<Limb.Node> stem = List.of();

    /** Ends of the branches. */
    @Builder.Default
    private List<Vec3> tips = new ArrayList<>();

    /** Places along the branches where something can hang down from a tree without leaves. */
    @Builder.Default
    private List<Vec3> boughs = new ArrayList<>();

    /** Places at the lower side of the crown where something can hang down. */
    @Builder.Default
    private List<Vec3> eaves = new ArrayList<>();

    // --- Cursor movement methods ---

    public void incrementY() {
        position.setY(position.getY() + 1);
    }

    public void decrementY() {
        position.setY(position.getY() - 1);
    }

    public void incrementX() {
        position.setX(position.getX() + 1);
    }

    public void decrementX() {
        position.setX(position.getX() - 1);
    }

    public void incrementZ() {
        position.setZ(position.getZ() + 1);
    }

    public void decrementZ() {
        position.setZ(position.getZ() - 1);
    }

    public void moveY(int delta) {
        position.setY(position.getY() + delta);
    }

    public void moveX(int delta) {
        position.setX(position.getX() + delta);
    }

    public void moveZ(int delta) {
        position.setZ(position.getZ() + delta);
    }

    // --- Group ---

    /**
     * Set the group. Updates the current painter if present.
     */
    public void setGroup(String group) {
        this.group = group;
        if (painter != null) {
            painter.setGroupId(group);
        }
    }

    // --- Level ---

    /**
     * Set the block level. Updates the current painter if present.
     */
    public void setLevel(Integer level) {
        this.level = level;
        if (painter != null) {
            painter.setLevel(level);
        }
    }

    // --- Painter methods ---

    /**
     * Set the current block type by creating a new painter.
     */
    public void setBlockType(String blockType) throws ModelBuilderException {
        this.painter = createPainter(blockType);
    }

    /**
     * Create a separate painter for the given block type.
     * Writes directly into this context's chunkDataMap via LayerWriteTarget.
     */
    public EditBlockPainter createPainter(String blockType) throws ModelBuilderException {
        BlockDef blockDef = BlockDef.of(blockType).orElse(null);
        if (blockDef == null) {
            throw new ModelBuilderException("Invalid blockType: " + blockType);
        }
        LayerWriteTarget writeTarget = new LayerWriteTarget(world, chunkDataMap);
        EditBlockPainter p = new EditBlockPainter();
        p.setBlockDef(blockDef);
        p.setLevel(level);
        p.setGroupId(group);
        p.setWriteTarget(writeTarget);
        return p;
    }

    /**
     * Paint a block at the current cursor position using the current painter.
     */
    public void paintAtCursor() {
        if (painter != null) {
            applyAutoLevel(painter, position.getY());
            painter.paint(position.getX(), position.getY(), position.getZ());
            count(position.getX(), position.getY(), position.getZ());
        }
    }

    /**
     * Paint a block at the given position using the current painter.
     */
    public void paintAt(int x, int y, int z) {
        if (painter != null) {
            applyAutoLevel(painter, y);
            painter.paint(x, y, z);
            count(x, y, z);
        }
    }

    /**
     * Paint a block at the current cursor position using a specific painter.
     */
    public void paintAtCursor(EditBlockPainter p) {
        if (p != null) {
            applyAutoLevel(p, position.getY());
            p.paint(position.getX(), position.getY(), position.getZ());
            count(position.getX(), position.getY(), position.getZ());
        }
    }

    /**
     * Paint a block at the given position using a specific painter.
     */
    public void paintAt(EditBlockPainter p, int x, int y, int z) {
        if (p != null) {
            applyAutoLevel(p, y);
            p.paint(x, y, z);
            count(x, y, z);
        }
    }

    /** Paint a block with its own geometry. */
    public void paintShaped(EditBlockPainter p, Vector3Int position, double[] offsets, Integer faceVisibility) {
        BlockDef plain = p.getBlockDef();
        p.setBlockDef(plain.withGeometry(offsets, faceVisibility));
        paintAt(p, position.getX(), position.getY(), position.getZ());
        p.setBlockDef(plain);
    }

    /** Whether a part of the plant can be there: above the ground and not painted yet. */
    public boolean isFree(Vector3Int position) {
        return position.getY() >= startY && !occupied.contains(position) && !blocked.test(position);
    }

    private void applyAutoLevel(EditBlockPainter p, int y) {
        if (fillBlockLevel && level == null) {
            p.setLevel(y - startY);
        }
    }

    private void count(int x, int y, int z) {
        blockCount++;
        occupied.add(Vector3Int.builder().x(x).y(y).z(z).build());
    }

    // --- Helper methods ---

    /** One painter for each of the 'blockTypes' of the step, or for its single 'blockType'. */
    public List<EditBlockPainter> createPainters(ResolvedStep step) throws ModelBuilderException {
        List<String> blockTypes = step.getStringList("blockTypes");
        if (blockTypes.isEmpty()) {
            blockTypes = step.getStringList("blockType");
        }
        if (blockTypes.isEmpty()) {
            throw new ModelBuilderException(step.getType() + ": missing required parameter 'blockType'");
        }
        List<EditBlockPainter> painters = new ArrayList<>(blockTypes.size());
        for (String blockType : blockTypes) {
            painters.add(createPainter(blockType));
        }
        return painters;
    }

    public EditBlockPainter pick(List<EditBlockPainter> painters) {
        return painters.get(random.nextInt(painters.size()));
    }

    /**
     * Value of a parameter of the step. If there are two with 'From' and 'To' appended to the name, it is a random
     * one between them.
     */
    public double randomDouble(ResolvedStep step, String name, double defaultValue) {
        double value = step.getDouble(name, defaultValue);
        double from = step.getDouble(name + "From", value);
        double to = step.getDouble(name + "To", Math.max(from, value));
        return from + random.nextDouble() * (to - from);
    }

    /** The same for whole numbers, both limits can be reached. */
    public int randomInt(ResolvedStep step, String name, int defaultValue) {
        int value = step.getInt(name, defaultValue);
        int from = step.getInt(name + "From", value);
        return randomInt(from, step.getInt(name + "To", Math.max(from, value)));
    }

    /** Center of the lower side of the position of the cursor. */
    public Vec3 cursorBase() {
        return new Vec3(position.getX() + 0.5, position.getY(), position.getZ() + 0.5);
    }

    /** Top of the trunk, or the cursor if there is none. */
    public Vec3 top() {
        return stem.isEmpty() ? cursorBase() : stem.getLast().position();
    }

    /**
     * Generate a random integer in the range [min, max] (inclusive).
     */
    public int randomInt(int min, int max) {
        if (min >= max) return min;
        return min + random.nextInt(max - min + 1);
    }
}
