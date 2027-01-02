package de.mhus.nimbus.world.generator.blocks;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.RotationXY;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.generator.blocks.generator.BlockSink;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.ModelEditService;
import de.mhus.nimbus.world.shared.layer.ModelEditService.EditResult;
import de.mhus.nimbus.world.shared.layer.ModelEditService.VerticalExtent;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Draws geometric shapes into the draft of a model, all of them as one change. */
@Service
@RequiredArgsConstructor
public class ModelDrawService {

    static final int MAX_BLOCKS = 20_000;

    /** Blocks that are tried, e.g. by a cut where there is nothing to remove. */
    static final int MAX_POSITIONS = 1_000_000;

    /** Hollow shapes look through their whole volume. */
    private static final int MAX_RADIUS = 256;

    private static final int MAX_LENGTH = 1000;
    private static final List<String> LENGTHS =
            List.of("width", "height", "depth", "length", "size", "steps", "wallHeight", "roofHeight", "bodyHeight");

    /** Any valid block type, a cut only needs the positions. */
    private static final String CUT_BLOCK = "n:s";

    private final BlockManipulatorService manipulatorService;
    private final ModelEditService modelService;
    private final ObjectMapper objectMapper;

    public record ShapeInfo(String name, String description) {}

    /** @param painters names for {@link Shape#painter()} */
    public record Catalog(List<ShapeInfo> shapes, Set<String> painters) {}

    /**
     * @param shape      name of a {@link ShapeManipulator}
     * @param block      block type, not needed for a cut
     * @param parameters of the shape and of the painter
     * @param painter    pattern or variation of the blocks, null for all alike
     * @param cut        remove the blocks at these positions instead of setting them
     * @param yaw        direction of all blocks, null for the one of the painter
     * @param pitch      tilt of all blocks, null for the one of the painter
     * @param extent     height the blocks fill, null for the shape of the block type
     */
    @Builder
    public record Shape(
            String shape,
            String block,
            Map<String, Object> parameters,
            String painter,
            boolean cut,
            Double yaw,
            Double pitch,
            VerticalExtent extent) {}

    public Catalog catalog() {
        return new Catalog(
                manipulatorService.getAvailableManipulators().stream()
                        .filter(ShapeManipulator.class::isInstance)
                        .map(shape -> new ShapeInfo(shape.getName(), shape.getDescription()))
                        .sorted(Comparator.comparing(ShapeInfo::name))
                        .toList(),
                manipulatorService.getPainterNames());
    }

    /**
     * Draw shapes one after the other, a later one covers the earlier ones.
     *
     * @param create true to start a new model
     */
    public EditResult draw(
            String worldId, String layerName, String model, boolean create, List<Shape> shapes, Integer epoch) {
        Canvas canvas = new Canvas(create ? Set.of() : modelService.findPositions(worldId, layerName, model, epoch));
        for (Shape shape : shapes) {
            canvas.use(shape);
            draw(worldId, shape, canvas);
        }
        return modelService.editBlocks(worldId, layerName, model, create, canvas.blocks, canvas.removed, epoch);
    }

    private void draw(String worldId, Shape shape, Canvas canvas) {
        if (!(manipulatorService.getManipulator(shape.shape()) instanceof ShapeManipulator manipulator)) {
            throw new IllegalArgumentException("Unknown shape: " + shape.shape() + ". Available: "
                    + catalog().shapes().stream().map(ShapeInfo::name).toList());
        }
        if (!shape.cut() && StringUtils.isBlank(shape.block())) {
            throw new IllegalArgumentException(shape.shape() + ": block is required");
        }
        ObjectNode parameters = shape.parameters() == null
                ? objectMapper.createObjectNode()
                : objectMapper.valueToTree(shape.parameters());
        requireSize(shape.shape(), parameters, "radius", MAX_RADIUS);
        LENGTHS.forEach(length -> requireSize(shape.shape(), parameters, length, MAX_LENGTH));
        parameters.put("blockType", shape.cut() ? CUT_BLOCK : shape.block());
        if (StringUtils.isNotBlank(shape.painter())) {
            String painter = shape.painter().toLowerCase(Locale.ROOT);
            if (!manipulatorService.getPainterNames().contains(painter)) {
                throw new IllegalArgumentException(
                        "Unknown painter: " + shape.painter() + ". Available: " + manipulatorService.getPainterNames());
            }
            parameters.put("painter", painter);
        }
        // Not executed by the service: it would add the shared defaults of the chat
        ManipulatorContext context = ManipulatorContext.builder()
                .service(manipulatorService)
                .worldId(worldId)
                .layerDataId("draw")
                .params(parameters)
                .blockSink(canvas)
                .build();
        ManipulatorResult result;
        try {
            result = manipulator.execute(context);
        } catch (BlockManipulatorException e) {
            throw new IllegalArgumentException(shape.shape() + ": " + e.getMessage(), e);
        }
        if (!result.isSuccess()) {
            throw new IllegalArgumentException(shape.shape() + ": " + result.getMessage());
        }
    }

    private static void requireSize(String shape, ObjectNode parameters, String name, int max) {
        JsonNode value = parameters.get(name);
        if (value != null && value.isNumber() && value.doubleValue() > max) {
            throw new IllegalArgumentException(shape + ": " + name + " can be " + max + " at most: " + value);
        }
    }

    /** Collects what the shapes paint. */
    @RequiredArgsConstructor
    private static final class Canvas implements BlockSink {

        private final Set<Vector3Int> existing;
        private final Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        private final Set<Vector3Int> removed = new LinkedHashSet<>();
        private Shape shape;
        private int positions;

        private void use(Shape next) {
            shape = next;
        }

        @Override
        public void write(Block block, String groupId) {
            countPosition();
            Vector3Int position = block.getPosition();
            if (shape.cut()) {
                blocks.remove(position);
                if (existing.contains(position)) {
                    removed.add(position);
                }
            } else {
                orient(block);
                removed.remove(position);
                blocks.put(
                        position,
                        LayerBlock.builder().block(block).group(groupId).build());
            }
            if (blocks.size() + removed.size() > MAX_BLOCKS) {
                throw new IllegalArgumentException(
                        "More than " + MAX_BLOCKS + " blocks, draw it in several calls or use a smaller shape");
            }
        }

        private void countPosition() {
            positions++;
            if (positions > MAX_POSITIONS) {
                throw new IllegalArgumentException("More than " + MAX_POSITIONS
                        + " positions to look at, draw it in several calls or use a smaller shape");
            }
        }

        private void orient(Block block) {
            if (shape.yaw() != null || shape.pitch() != null) {
                block.setRotation(RotationXY.builder()
                        .x(shape.pitch() == null ? 0 : shape.pitch())
                        .y(shape.yaw() == null ? 0 : shape.yaw())
                        .build());
            }
            if (shape.extent() != null) {
                block.setOffsets(shape.extent().toOffsets());
            }
        }

        @Override
        public boolean exists(int x, int y, int z) {
            countPosition();
            Vector3Int position = Vector3Int.builder().x(x).y(y).z(z).build();
            return blocks.containsKey(position) || existing.contains(position) && !removed.contains(position);
        }
    }
}
