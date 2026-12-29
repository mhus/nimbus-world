package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.GroundSurveyService;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundColumn;
import de.mhus.nimbus.world.shared.world.GroundSurveyService.GroundLevel;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Checks how a model fits its surroundings: the ground below it and the layers
 * that are drawn above its own.
 */
@Component
@RequiredArgsConstructor
class ModelSitePlanner {

    private final GroundSurveyService surveyService;
    private final WLayerService layerService;

    /** Columns on which a model stands with the ground of those that have any. */
    record Footprint(int lowestY, Set<GroundColumn> columns, Map<GroundColumn, GroundLevel> ground) {

        Integer minGround() {
            return ground.values().stream()
                    .map(GroundLevel::height)
                    .min(Integer::compare)
                    .orElse(null);
        }

        Integer maxGround() {
            return ground.values().stream()
                    .map(GroundLevel::height)
                    .max(Integer::compare)
                    .orElse(null);
        }

        int waterColumns() {
            return (int) ground.values().stream().filter(GroundLevel::water).count();
        }

        int columnsWithoutGround() {
            return columns.size() - ground.size();
        }

        /** Positions between the ground and the lowest blocks of the model. */
        List<Vector3Int> gaps() {
            List<Vector3Int> gaps = new ArrayList<>();
            ground.forEach((column, level) -> {
                for (int y = level.height() + 1; y < lowestY; y++) {
                    gaps.add(Vector3Int.builder()
                            .x(column.x())
                            .y(y)
                            .z(column.z())
                            .build());
                }
            });
            return gaps;
        }
    }

    /**
     * Measure the ground below the lowest blocks of a model and the space enclosed
     * by them.
     *
     * @param blocks blocks at their world position, at least one other than air
     */
    Footprint measure(WLayer layer, Integer epoch, Collection<LayerBlock> blocks) {
        List<Vector3Int> positions = visiblePositions(blocks);
        int lowestY = positions.stream().mapToInt(Vector3Int::getY).min().orElseThrow();
        Set<GroundColumn> columns = fill(positions.stream()
                .filter(position -> position.getY() == lowestY)
                .map(position -> new GroundColumn(position.getX(), position.getZ()))
                .collect(Collectors.toSet()));
        WorldId world = WorldId.of(layer.getWorldId()).orElseThrow();
        return new Footprint(lowestY, columns, surveyService.groundLevels(world, epochOf(layer, epoch), columns));
    }

    /**
     * Blocks of a model that cannot be seen because a layer above has a block at the
     * same position.
     *
     * @return number of blocks by layer name, empty if everything is visible
     */
    Map<String, Integer> findHiddenBlocks(WLayer layer, Collection<LayerBlock> blocks) {
        List<Vector3Int> positions = visiblePositions(blocks);
        Map<String, Integer> hidden = new TreeMap<>();
        for (WLayer other : layerService.findByWorldId(layer.getWorldId())) {
            if (other.isEnabled() && other.getOrder() > layer.getOrder() && sharesEpoch(layer, other)) {
                int count = layerService.findTerrainPositions(other, positions).size();
                if (count > 0) {
                    hidden.put(other.getName(), count);
                }
            }
        }
        return hidden;
    }

    /** Number of positions at which the layer itself has blocks already. */
    int countCoveredBlocks(WLayer layer, Collection<LayerBlock> blocks) {
        return layerService
                .findTerrainPositions(layer, visiblePositions(blocks))
                .size();
    }

    /** Add the columns that lie between others in both directions, such as the floor inside of walls. */
    private static Set<GroundColumn> fill(Set<GroundColumn> columns) {
        Set<GroundColumn> rows = new HashSet<>();
        columns.stream().collect(Collectors.groupingBy(GroundColumn::z)).forEach((z, row) -> {
            var range = row.stream().mapToInt(GroundColumn::x).summaryStatistics();
            for (int x = range.getMin(); x <= range.getMax(); x++) {
                rows.add(new GroundColumn(x, z));
            }
        });
        Set<GroundColumn> filled = new HashSet<>(columns);
        columns.stream().collect(Collectors.groupingBy(GroundColumn::x)).forEach((x, line) -> {
            var range = line.stream().mapToInt(GroundColumn::z).summaryStatistics();
            for (int z = range.getMin(); z <= range.getMax(); z++) {
                GroundColumn column = new GroundColumn(x, z);
                if (rows.contains(column)) {
                    filled.add(column);
                }
            }
        });
        return filled;
    }

    private static List<Vector3Int> visiblePositions(Collection<LayerBlock> blocks) {
        return blocks.stream()
                .map(LayerBlock::getBlock)
                .filter(block -> !BlockUtil.isAirType(block.getBlockTypeId()))
                .map(block -> block.getPosition())
                .toList();
    }

    private static boolean sharesEpoch(WLayer layer, WLayer other) {
        return layer.getEpoches() != null
                && other.getEpoches() != null
                && !Collections.disjoint(layer.getEpoches(), other.getEpoches());
    }

    /** The requested epoch, otherwise the first one in which the layer is visible. */
    private static int epochOf(WLayer layer, Integer epoch) {
        if (epoch != null) {
            return epoch;
        }
        return layer.getEpoches() == null || layer.getEpoches().isEmpty() ? 0 : Collections.min(layer.getEpoches());
    }
}
