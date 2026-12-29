package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.shared.types.Identifiable;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Blocks of one chunk of a GROUND layer that were changed by a commit, so that the
 * commit can be undone. Managed by {@link WLayerTerrainChangeService}.
 */
@Document(collection = "w_layer_terrain_changes")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WLayerTerrainChange implements Identifiable {

    @Id
    private String id;

    private String worldId;

    /** References WLayer.layerDataId. */
    @Indexed
    private String layerDataId;

    /** Shared by all chunks that were changed together. */
    @Indexed
    private String commitId;

    private String chunkKey;

    private int blockCount;

    private ModelEditService.Bounds bounds;

    /** Compressed JSON of the {@link TerrainBlockChange}s, in the format of the terrain itself. */
    private byte[] data;

    private Instant createdAt;
}
