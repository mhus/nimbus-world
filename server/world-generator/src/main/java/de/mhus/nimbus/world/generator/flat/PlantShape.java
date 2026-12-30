package de.mhus.nimbus.world.generator.flat;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.WLayerTerrainChangeService.TerrainColumn;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * One plant with all of its blocks, e.g. a tree with its crown.
 *
 * @param foot lowest block, it decides where the plant stands
 */
record PlantShape(LayerBlock foot, List<LayerBlock> blocks) {

    TerrainColumn footColumn() {
        return columnOf(foot);
    }

    int footLevel() {
        return levelOf(foot);
    }

    int topLevel() {
        return blocks.stream().mapToInt(PlantShape::levelOf).max().orElseThrow();
    }

    /**
     * Find the plants of a group. A group is one plant or several of the same kind close to each other. Blocks that
     * are not connected to a plant, e.g. leaves at the end of a branch, belong to the nearest one.
     */
    static List<PlantShape> split(List<LayerBlock> group, GroundSurface ground) {
        List<PlantShape> parts = findConnected(group).stream()
                .map(PlantShape::of)
                .sorted(Comparator.comparingInt(part -> -part.blocks().size()))
                .toList();
        // All plants of a group are built the same way, so their feet are too
        String footType = typeOf(parts.getFirst().foot());
        List<PlantShape> plants = new ArrayList<>();
        List<PlantShape> loose = new ArrayList<>();
        for (PlantShape part : parts) {
            if (plants.isEmpty() || typeOf(part.foot()).equals(footType) && part.isRooted(ground)) {
                plants.add(part);
            } else {
                loose.add(part);
            }
        }
        for (PlantShape part : loose) {
            plants.stream()
                    .min(Comparator.comparingInt(plant -> plant.distanceTo(part)))
                    .orElseThrow()
                    .blocks()
                    .addAll(part.blocks());
        }
        return plants.stream().flatMap(plant -> plant.splitColumns(ground)).toList();
    }

    /** Small plants that grow side by side touch each other, but each of them stands on its own. */
    private Stream<PlantShape> splitColumns(GroundSurface ground) {
        Map<TerrainColumn, List<LayerBlock>> columns = new HashMap<>();
        blocks.forEach(block -> columns.computeIfAbsent(columnOf(block), column -> new ArrayList<>())
                .add(block));
        List<PlantShape> plants = columns.values().stream().map(PlantShape::of).toList();
        return plants.stream().allMatch(plant -> typeOf(plant.foot).equals(typeOf(foot)) && plant.isRooted(ground))
                ? plants.stream()
                : Stream.of(this);
    }

    private static PlantShape of(List<LayerBlock> blocks) {
        LayerBlock foot = blocks.stream()
                .min(Comparator.comparingInt(PlantShape::levelOf))
                .orElseThrow();
        return new PlantShape(foot, blocks);
    }

    private boolean isRooted(GroundSurface ground) {
        GroundSurface.Footing footing = ground.findFooting(footColumn());
        return footing != null && footLevel() <= footing.standingLevel(footing.isAfloat(footLevel())) + 1;
    }

    private int distanceTo(PlantShape other) {
        return Math.max(
                Math.abs(footColumn().x() - other.footColumn().x()),
                Math.abs(footColumn().z() - other.footColumn().z()));
    }

    /** Blocks that touch each other, also at their edges and corners. */
    private static List<List<LayerBlock>> findConnected(List<LayerBlock> group) {
        Map<Vector3Int, List<LayerBlock>> open = new HashMap<>();
        group.forEach(block -> open.computeIfAbsent(block.getBlock().getPosition(), position -> new ArrayList<>())
                .add(block));
        List<List<LayerBlock>> parts = new ArrayList<>();
        while (!open.isEmpty()) {
            List<LayerBlock> part = new ArrayList<>();
            Deque<Vector3Int> next = new ArrayDeque<>();
            next.add(open.keySet().iterator().next());
            while (!next.isEmpty()) {
                Vector3Int position = next.poll();
                List<LayerBlock> found = open.remove(position);
                if (found == null) {
                    continue;
                }
                part.addAll(found);
                for (int x = -1; x <= 1; x++) {
                    for (int y = -1; y <= 1; y++) {
                        for (int z = -1; z <= 1; z++) {
                            next.add(Vector3Int.builder()
                                    .x(position.getX() + x)
                                    .y(position.getY() + y)
                                    .z(position.getZ() + z)
                                    .build());
                        }
                    }
                }
            }
            parts.add(part);
        }
        return parts;
    }

    private static TerrainColumn columnOf(LayerBlock block) {
        Vector3Int position = block.getBlock().getPosition();
        return new TerrainColumn(position.getX(), position.getZ());
    }

    private static int levelOf(LayerBlock block) {
        return block.getBlock().getPosition().getY();
    }

    private static String typeOf(LayerBlock block) {
        return block.getBlock().getBlockTypeId();
    }
}
