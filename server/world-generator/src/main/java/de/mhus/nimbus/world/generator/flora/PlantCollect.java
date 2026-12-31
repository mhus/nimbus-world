package de.mhus.nimbus.world.generator.flora;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.world.shared.layer.CollectRule;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Lets players collect a plant.
 *
 * @param reward   see {@link CollectRule}
 * @param cooldown seconds until it has grown again, null for the default
 * @param status   status of the blocks while they are empty, null for the default
 * @param blocks   types of the blocks that can be collected, each on its own, e.g. the leaves with apples. Null for the
 *                 lowest block of the plant
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlantCollect(String reward, Integer cooldown, String status, List<String> blocks) {

    CollectRule toRule() {
        return new CollectRule(reward, cooldown, status);
    }

    void applyTo(List<LayerBlock> plant) {
        CollectRule rule = toRule();
        Stream<LayerBlock> collected = blocks == null || blocks.isEmpty()
                ? plant.stream()
                        .min(Comparator.comparingInt(
                                block -> block.getBlock().getPosition().getY()))
                        .stream()
                : plant.stream()
                        .filter(block -> blocks.contains(block.getBlock().getBlockTypeId()));
        collected.forEach(block -> block.setBlock(rule.applyTo(block.getBlock())));
    }
}
