package de.mhus.nimbus.world.shared.region;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RItemRepository extends MongoRepository<RItem, String> {

    Optional<RItem> findByRegionIdAndItemId(String regionId, String itemId);

    List<RItem> findByRegionIdAndItemIdIn(String regionId, Collection<String> itemIds);

    void deleteByRegionIdAndItemId(String regionId, String itemId);
}
