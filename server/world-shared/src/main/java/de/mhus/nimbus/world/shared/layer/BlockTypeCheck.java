package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;

/** Refuses blocks nobody could see. */
@UtilityClass
class BlockTypeCheck {

    /** Make sure that all block types exist and none of them is air. */
    void require(WBlockTypeService blockTypeService, String worldId, Collection<String> blockIds) {
        WorldId world =
                WorldId.of(worldId).orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId));
        Set<String> unknown = new TreeSet<>();
        for (String blockId : blockIds) {
            if (StringUtils.isBlank(blockId) || BlockUtil.isAirType(blockId)) {
                throw new IllegalArgumentException("Blocks to set need a blockId other than air, use remove for air");
            }
            if (blockTypeService.findByBlockId(world, blockId).isEmpty()) {
                unknown.add(blockId);
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown block types: " + String.join(", ", unknown));
        }
    }
}
