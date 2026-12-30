package de.mhus.nimbus.world.shared.world;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/**
 * MongoDB Repository for WItemPosition entities.
 * Manages item positions in world chunks.
 */
@Repository
public interface WItemPositionRepository extends MongoRepository<WItemPosition, String> {

    // EPOCH-UNFILTERED: returns data across all epochs.
    List<WItemPosition> findByWorldId(String worldId);

    /**
     * Find everything stored for a chunk, disabled items and tombstones too.
     * EPOCH-UNFILTERED: returns data across all epochs.
     */
    List<WItemPosition> findByWorldIdAndChunk(String worldId, String chunk);

    /**
     * Delete all item positions for a world.
     * Used for instance cleanup (hard delete of all COW data).
     */
    void deleteByWorldId(String worldId);

    List<WItemPosition> findByWorldIdAndChunkAndEnabledAndEpochesContaining(
            String worldId, String chunk, boolean enabled, int epoch);

    List<WItemPosition> findByWorldIdAndEpochesContaining(String worldId, int epoch);
}
