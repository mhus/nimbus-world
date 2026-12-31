package de.mhus.nimbus.world.shared.layer;

import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/**
 * MongoDB Repository for WEditCache entities.
 */
@Repository
public interface WEditCacheRepository extends MongoRepository<WEditCache, String> {

    /**
     * Find all cached blocks for a specific world and chunk.
     * Returns list because no lock on table - may contain duplicates.
     *
     * @param worldId World identifier
     * @param chunk Chunk identifier
     * @return List of cached blocks (may contain duplicates)
     */
    List<WEditCache> findByWorldIdAndChunk(String worldId, String chunk);

    /**
     * Find all cached blocks for a specific world and layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return List of cached blocks
     */
    List<WEditCache> findByWorldIdAndLayerDataId(String worldId, String layerDataId);

    /**
     * Find all cached blocks for a specific world, layer and chunk.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param chunk Chunk identifier
     * @return List of cached blocks (may contain duplicates)
     */
    List<WEditCache> findByWorldIdAndLayerDataIdAndChunk(String worldId, String layerDataId, String chunk);

    /**
     * Find cached block by world, layer, and coordinates.
     * With unique index, this should return at most one result.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return List of cached blocks (should be 0 or 1 with unique index)
     */
    List<WEditCache> findByWorldIdAndLayerDataIdAndXAndYAndZ(String worldId, String layerDataId, int x, int y, int z);

    /**
     * Find cached block by world, layer, model, and coordinates.
     * With unique index, this returns at most one result.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @param modelName Model name (null for GROUND layers)
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return Cached block if found, empty list otherwise
     */
    List<WEditCache> findByWorldIdAndLayerDataIdAndModelNameAndXAndYAndZ(
            String worldId, String layerDataId, String modelName, int x, int y, int z);

    /**
     * Delete all cached blocks for a specific world and layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     */
    void deleteByWorldIdAndLayerDataId(String worldId, String layerDataId);

    /** Delete many cached blocks with one request, deleteAll sends one for each. */
    void deleteByIdIn(Collection<String> ids);

    /**
     * Delete the cached blocks of one model.
     *
     * @return number of deleted blocks
     */
    long deleteByWorldIdAndLayerDataIdAndModelName(String worldId, String layerDataId, String modelName);

    /**
     * Count cached blocks for a specific world and layer.
     *
     * @param worldId World identifier
     * @param layerDataId Layer data identifier
     * @return Number of cached blocks
     */
    long countByWorldIdAndLayerDataId(String worldId, String layerDataId);

    /**
     * Find all cached blocks at exact world coordinates (across all layers and models).
     *
     * @param worldId World identifier
     * @param x X coordinate
     * @param y Y coordinate
     * @param z Z coordinate
     * @return List of cached blocks at this position
     */
    List<WEditCache> findByWorldIdAndXAndYAndZ(String worldId, int x, int y, int z);

    /**
     * Check existence of cached blocks for a specific world and chunk.
     * @param id
     * @param chunkKey
     * @return
     */
    boolean existsByWorldIdAndChunk(String id, String chunkKey);

    /**
     * Find all cached blocks where worldId matches regex and has given layerDataId.
     * Used for "All epochs" queries where worldId pattern is "^baseWorldId::e-\\d+$".
     *
     * @param worldIdRegex Regex pattern for worldId
     * @param layerDataId Layer data identifier
     * @return List of cached blocks across matching worldIds
     */
    List<WEditCache> findByWorldIdRegexAndLayerDataId(String worldIdRegex, String layerDataId);

    /**
     * Count cached blocks where worldId matches regex and has given layerDataId.
     *
     * @param worldIdRegex Regex pattern for worldId
     * @param layerDataId Layer data identifier
     * @return Number of matching cached blocks
     */
    long countByWorldIdRegexAndLayerDataId(String worldIdRegex, String layerDataId);

    /**
     * Find all cached blocks where worldId matches regex.
     * Used for "All epochs" statistics.
     *
     * @param worldIdRegex Regex pattern for worldId
     * @return List of cached blocks across matching worldIds
     */
    List<WEditCache> findByWorldIdRegex(String worldIdRegex);
}
