package de.mhus.nimbus.world.shared.generator;

import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

@Repository
interface WFlatStepRepository extends MongoRepository<WFlatStep, String> {

    Optional<WFlatStep> findFirstByFlatOrderByCreatedAtDescIdDesc(String flat);

    void deleteByFlat(String flat);

    void deleteByWorldId(String worldId);
}
