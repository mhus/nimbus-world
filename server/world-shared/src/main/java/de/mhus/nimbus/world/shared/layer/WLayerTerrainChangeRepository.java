package de.mhus.nimbus.world.shared.layer;

import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
interface WLayerTerrainChangeRepository extends MongoRepository<WLayerTerrainChange, String> {

    List<WLayerTerrainChange> findByCommitId(String commitId);

    void deleteByCommitIdIn(Collection<String> commitIds);

    void deleteByLayerDataId(String layerDataId);
}
