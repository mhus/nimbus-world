package de.mhus.nimbus.world.shared.instance;

import de.mhus.nimbus.world.shared.world.WChestService;
import de.mhus.nimbus.world.shared.world.WWorldInstanceListener;
import de.mhus.nimbus.world.shared.world.WorldInstanceEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Cleans up WChest COW overlays and tombstones when a world instance is deleted.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WChestInstanceListener implements WWorldInstanceListener {

    private final WChestService chestService;

    @Override
    public void worldInstanceCreated(WorldInstanceEvent event) {}

    @Override
    public void worldInstanceDeleted(WorldInstanceEvent event) {
        for (String instanceWorldId : event.getWorldIds()) {
            chestService.deleteByWorldId(instanceWorldId);
            log.info("Deleted WChest data for instance {}", instanceWorldId);
        }
    }
}
