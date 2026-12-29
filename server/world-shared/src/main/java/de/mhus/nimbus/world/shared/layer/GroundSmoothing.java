package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;

/**
 * Turns steps of the ground into slopes by moving the top corners of its surface blocks.
 *
 * <p>Four columns meet at each corner. All of them move it towards their mean height, so that a step of
 * one block becomes a continuous slope. How far a column moves it depends only on the heights around the
 * corner, therefore columns of the same height always stay connected.
 */
@RequiredArgsConstructor
class GroundSmoothing {

    /** Two columns that differ by one block meet halfway. */
    private static final double MAX_OFFSET = 0.5;

    private static final int OFFSET_COUNT = 24;

    private final GroundTerrain terrain;

    /** The corner with the lowest x and z of the column with the same coordinates. */
    private record Corner(int x, int z) {

        List<PathFinder.Column> columns() {
            return List.of(
                    new PathFinder.Column(x - 1, z - 1),
                    new PathFinder.Column(x, z - 1),
                    new PathFinder.Column(x - 1, z),
                    new PathFinder.Column(x, z));
        }
    }

    /** Smooth all corners of the columns, which includes those of the ground next to them. */
    void smooth(Collection<PathFinder.Column> columns) {
        Set<Corner> corners = new LinkedHashSet<>();
        for (PathFinder.Column column : columns) {
            corners.add(new Corner(column.x(), column.z()));
            corners.add(new Corner(column.x() + 1, column.z()));
            corners.add(new Corner(column.x(), column.z() + 1));
            corners.add(new Corner(column.x() + 1, column.z() + 1));
        }
        corners.forEach(this::smooth);
    }

    private void smooth(Corner corner) {
        List<PathFinder.Column> columns = corner.columns().stream()
                .filter(column -> terrain.ground(column.x(), column.z()) != null)
                .toList();
        // Water, plants and buildings stand on the full height of a block
        boolean flat = columns.size() < corner.columns().size()
                || columns.stream()
                        .anyMatch(column ->
                                !terrain.isFree(column.x(), terrain.ground(column.x(), column.z()), column.z()));
        List<Integer> heights = columns.stream()
                .map(column -> terrain.ground(column.x(), column.z()))
                .toList();
        for (PathFinder.Column column : columns) {
            double offset = flat ? 0 : offset(terrain.ground(column.x(), column.z()), heights);
            move(column, corner, (float) offset);
        }
    }

    static double offset(int height, List<Integer> heights) {
        double mean = heights.stream().mapToInt(Integer::intValue).average().orElse(height);
        double offset = Math.clamp(mean - height, -MAX_OFFSET, MAX_OFFSET);
        // The side of a higher column is not drawn below this one, going down would open a gap to it
        return Collections.max(heights) > height ? Math.max(0, offset) : offset;
    }

    private void move(PathFinder.Column column, Corner corner, float offset) {
        LayerBlock surface = terrain.surface(column.x(), column.z());
        List<Float> current = surface.getBlock().getOffsets();
        int index = offsetIndex(column, corner);
        float before = current == null || current.size() <= index ? 0 : current.get(index);
        if (before == offset) {
            return;
        }
        List<Float> offsets = new ArrayList<>(Collections.nCopies(OFFSET_COUNT, 0f));
        if (current != null) {
            for (int i = 0; i < Math.min(OFFSET_COUNT, current.size()); i++) {
                offsets.set(i, current.get(i));
            }
        }
        offsets.set(index, offset);
        terrain.set(surface.getBlock().getPosition(), withOffsets(surface, offsets));
    }

    /** Offsets are x, y and z of the four bottom corners, then of the top corners around the block. */
    private static int offsetIndex(PathFinder.Column column, Corner corner) {
        boolean east = corner.x() > column.x();
        boolean south = corner.z() > column.z();
        int topCorner = south ? (east ? 2 : 3) : (east ? 1 : 0);
        return (4 + topCorner) * 3 + 1;
    }

    private static LayerBlock withOffsets(LayerBlock source, List<Float> offsets) {
        Block block = source.getBlock();
        return LayerBlock.builder()
                .block(Block.builder()
                        .position(block.getPosition())
                        .blockTypeId(block.getBlockTypeId())
                        .offsets(offsets)
                        .rotation(block.getRotation())
                        .faceVisibility(block.getFaceVisibility())
                        .status(block.getStatus())
                        .modifiers(block.getModifiers())
                        .metadata(block.getMetadata())
                        .level(block.getLevel())
                        .source(block.getSource())
                        .build())
                .metadata(source.getMetadata())
                .group(source.getGroup())
                .build();
    }
}
