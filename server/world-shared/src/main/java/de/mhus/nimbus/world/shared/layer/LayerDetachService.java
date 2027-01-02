package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Lets a layer go on separately in some of its epochs, together with what editors have not committed there yet. */
@Service
@RequiredArgsConstructor
public class LayerDetachService {

    private final WLayerService layerService;
    private final WEditCacheService cacheService;
    private final WEditCacheDirtyService dirtyService;
    private final WWorldService worldService;
    private final LayerWriteLock writeLock;

    /**
     * Give some epochs of a layer a copy with the same content, from now on changes of one do not touch the other.
     *
     * @param epoches epochs that leave the layer, at least one has to stay
     * @param newName name of the copy
     * @throws IllegalArgumentException if the layer does not belong to these epochs or the name is taken
     */
    public WLayer detach(String worldId, String layerName, List<Integer> epoches, String newName) {
        WLayer source = layerService
                .findByWorldIdAndName(worldId, layerName)
                .orElseThrow(() -> new IllegalArgumentException("Layer not found: " + layerName));
        String baseWorldId = source.getWorldId();
        List<WWorld> editorWorlds = epoches.stream()
                .map(epoch -> requireWorld(WorldId.worldWithInstance(baseWorldId, "e-" + epoch)))
                .toList();
        // A commit meanwhile would be missing in the copy
        return writeLock.call(baseWorldId, source.getLayerDataId(), () -> {
            WLayer detached = layerService.detachEpoches(baseWorldId, layerName, epoches, newName);
            editorWorlds.forEach(world -> moveDrafts(world, source.getLayerDataId(), detached.getLayerDataId()));
            return detached;
        });
    }

    private void moveDrafts(WWorld editorWorld, String layerDataId, String newLayerDataId) {
        cacheService.moveToLayer(editorWorld, layerDataId, newLayerDataId);
        if (dirtyService.isDirty(editorWorld.getWorldId(), layerDataId)) {
            dirtyService.clearDirty(editorWorld.getWorldId(), layerDataId);
            dirtyService.markLayerDirty(editorWorld.getWorldId(), newLayerDataId);
        }
    }

    private WWorld requireWorld(String worldId) {
        return worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
    }
}
