package de.mhus.nimbus.world.shared.layer;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps the last changes of the models of each layer.
 */
@Service
@RequiredArgsConstructor
public class WLayerModelChangeService {

    /** Snapshots contain all blocks of a model, so only a limited number is kept. */
    static final int MAX_CHANGES_PER_LAYER = 30;

    private final WLayerModelChangeRepository repository;
    private final MongoTemplate mongoTemplate;

    /**
     * Remember a change and drop the oldest ones of the layer.
     *
     * @param before complete model before the change, null if it was created
     * @param after  model after the change, null if it was removed
     */
    @Transactional
    public void record(WLayerModelChange.Action action, WLayerModel before, WLayerModel after) {
        WLayerModel model = after == null ? before : after;
        repository.save(WLayerModelChange.builder()
                .worldId(model.getWorldId())
                .layerDataId(model.getLayerDataId())
                .modelId(model.getId())
                .modelName(model.getName())
                .action(action)
                .before(before)
                .updatedAtAfter(after == null ? null : after.getUpdatedAt())
                .createdAt(Instant.now())
                .build());

        Query outdated = latestFirst(model.getLayerDataId(), null).skip(MAX_CHANGES_PER_LAYER);
        outdated.fields().include("_id");
        List<String> ids = mongoTemplate.find(outdated, WLayerModelChange.class).stream()
                .map(WLayerModelChange::getId)
                .toList();
        if (!ids.isEmpty()) {
            repository.deleteAllById(ids);
        }
    }

    /**
     * Changes of a layer, latest first, without the blocks of the snapshots.
     *
     * @param modelName only changes of this model, null for all
     */
    @Transactional(readOnly = true)
    public List<WLayerModelChange> findChanges(String layerDataId, String modelName) {
        Query query = latestFirst(layerDataId, modelName);
        query.fields().exclude("before.content");
        return mongoTemplate.find(query, WLayerModelChange.class);
    }

    /** Latest change with its complete snapshot. */
    @Transactional(readOnly = true)
    public Optional<WLayerModelChange> findLatest(String layerDataId, String modelName) {
        return Optional.ofNullable(mongoTemplate.findOne(latestFirst(layerDataId, modelName), WLayerModelChange.class));
    }

    @Transactional
    public void delete(WLayerModelChange change) {
        repository.deleteById(change.getId());
    }

    @Transactional
    public void deleteByLayerDataId(String layerDataId) {
        repository.deleteByLayerDataId(layerDataId);
    }

    private static Query latestFirst(String layerDataId, String modelName) {
        Criteria criteria = Criteria.where("layerDataId").is(layerDataId);
        if (StringUtils.isNotBlank(modelName)) {
            criteria = criteria.and("modelName").is(modelName);
        }
        return new Query(criteria).with(Sort.by(Sort.Direction.DESC, "createdAt", "_id"));
    }
}
