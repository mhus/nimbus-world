package de.mhus.nimbus.world.shared.layer;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
interface WLayerModelChangeRepository extends MongoRepository<WLayerModelChange, String> {

    void deleteByLayerDataId(String layerDataId);
}
