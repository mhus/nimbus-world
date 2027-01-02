package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for managing item positions in the world.
 * Items are stored per chunk for efficient spatial queries.
 *
 * Item positions exist separately for each world/zone/instance.
 * Each world context is treated as a separate instance.
 * No storage functionality supported (always world-instance-specific).
 * List loading does NOT fall back to main world.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WItemPositionService {

    private final WItemPositionRepository repository;
    private final RItemService itemService;
    private final WWorldService worldService;
    private final MongoTemplate mongoTemplate;

    /**
     * Put an item at its position, it replaces the item that lies there. Fractions of the position are dropped.
     * For player instances the item is stored in the instance, for editor instances in the base world.
     *
     * @param worldId      World identifier (can be main world, instance, or zone)
     * @param itemBlockRef item with position and display data
     * @param epoch        epoch the item belongs to, the place is not changed for other epochs
     */
    @Transactional
    public WItemPosition put(WorldId worldId, ItemBlockRef itemBlockRef, int epoch) {
        requireNoCollection(worldId);
        if (itemBlockRef == null || StringUtils.isBlank(itemBlockRef.getName()) || itemBlockRef.getPosition() == null) {
            throw new IllegalArgumentException("An item needs a name and a position");
        }
        Vector3Int position = WItemPosition.blockPosition(itemBlockRef.getPosition());
        itemBlockRef.setPosition(Vector3.builder()
                .x(position.getX())
                .y(position.getY())
                .z(position.getZ())
                .build());
        String chunk = chunkKey(worldId, position);
        vacate(worldId, chunk, position, epoch);
        return insert(worldId, chunk, itemBlockRef, epoch);
    }

    /**
     * Take the item away that lies at a position. Only one gets it if several try it at the same time.
     *
     * @return the item, empty if there is none
     */
    @Transactional
    public Optional<WItemPosition> remove(WorldId worldId, Vector3Int position, int epoch) {
        WItemPosition item = getItemAt(worldId, position.getX(), position.getY(), position.getZ(), epoch)
                .orElse(null);
        if (item == null) {
            return Optional.empty();
        }
        String chunk = chunkKey(worldId, position);
        if (!storedWorldId(worldId).equals(item.getWorldId())) {
            return hide(worldId, chunk, position, item, epoch) ? Optional.of(item) : Optional.empty();
        }
        if (!release(item, isPlayerInstance(worldId), epoch)) {
            return Optional.empty();
        }
        vacate(worldId, chunk, position, epoch);
        if (isPlayerInstance(worldId)) {
            // What was put there in the instance may cover an item of the base world, it must not appear again
            baseItems(worldId, chunk, epoch).stream()
                    .filter(covered -> isAt(covered, position))
                    .findFirst()
                    .ifPresent(covered -> hide(worldId, chunk, position, covered, epoch));
        }
        return Optional.of(item);
    }

    /**
     * Get all items in a chunk that are visible in an epoch.
     * For instance worlds: merges base world items with instance overrides (COW).
     */
    @Transactional(readOnly = true)
    public List<ItemBlockRef> getItemsInChunk(WorldId worldId, int cx, int cz, int epoch) {
        requireNoCollection(worldId);
        return visibleInChunk(worldId, TypeUtil.toStringChunkCoord(cx, cz), epoch).stream()
                .map(WItemPosition::getPublicData)
                .toList();
    }

    /**
     * Get all items in a world that are visible in an epoch.
     * For instance worlds: merges base world items with instance overrides (COW).
     */
    @Transactional(readOnly = true)
    public List<WItemPosition> getAllItems(WorldId worldId, int epoch) {
        requireNoCollection(worldId);
        List<WItemPosition> base = repository.findByWorldIdAndEpochesContaining(
                worldId.toBaseWorldId().getId(), epoch);
        return visible(base, isPlayerInstance(worldId) ? repository.findByWorldId(worldId.getId()) : List.of());
    }

    /** Find the item that lies at a position in an epoch. */
    @Transactional(readOnly = true)
    public Optional<WItemPosition> getItemAt(WorldId worldId, int x, int y, int z, int epoch) {
        requireNoCollection(worldId);
        Vector3Int position = Vector3Int.builder().x(x).y(y).z(z).build();
        return visibleInChunk(worldId, chunkKey(worldId, position), epoch).stream()
                .filter(item -> isAt(item, position))
                .findFirst();
    }

    private List<WItemPosition> visibleInChunk(WorldId worldId, String chunk, int epoch) {
        return visible(
                baseItems(worldId, chunk, epoch),
                isPlayerInstance(worldId) ? repository.findByWorldIdAndChunk(worldId.getId(), chunk) : List.of());
    }

    private static List<WItemPosition> visible(List<WItemPosition> base, List<WItemPosition> instance) {
        return CowUtil.merge(base, instance).stream()
                .filter(item -> item.isEnabled() && item.getPublicData() != null)
                .toList();
    }

    private List<WItemPosition> baseItems(WorldId worldId, String chunk, int epoch) {
        return repository.findByWorldIdAndChunkAndEnabledAndEpochesContaining(
                worldId.toBaseWorldId().getId(), chunk, true, epoch);
    }

    /** Remove what is stored at a place, items that are used in other epochs too only leave this one. */
    private void vacate(WorldId worldId, String chunk, Vector3Int position, int epoch) {
        boolean instance = isPlayerInstance(worldId);
        for (WItemPosition item : repository.findByWorldIdAndChunk(storedWorldId(worldId), chunk)) {
            if (!isAt(item, position)) {
                continue;
            }
            release(item, instance, epoch);
        }
    }

    /**
     * Take a stored item out of an epoch, it is deleted if no other one uses it.
     *
     * @return false if somebody else was faster
     */
    private boolean release(WItemPosition item, boolean instance, int epoch) {
        boolean usedInOthers =
                item.getEpoches() != null && item.getEpoches().stream().anyMatch(other -> other != epoch);
        Query query = new Query(Criteria.where("id").is(item.getId()));
        if (instance || !usedInOthers || !item.isEnabled()) {
            return mongoTemplate.remove(query, WItemPosition.class).getDeletedCount() > 0;
        }
        query.addCriteria(Criteria.where("epoches").is(epoch));
        Update update = new Update().pull("epoches", epoch).set("updatedAt", Instant.now());
        return mongoTemplate.updateFirst(query, update, WItemPosition.class).getModifiedCount() > 0;
    }

    private WItemPosition insert(WorldId worldId, String chunk, ItemBlockRef item, int epoch) {
        return repository.save(position(worldId, chunk, item, epoch).build());
    }

    /**
     * Hide an item of the base world in an instance. The tombstone has the place as its id, so there is only one.
     *
     * @return false if it is already hidden
     */
    private boolean hide(WorldId worldId, String chunk, Vector3Int place, WItemPosition item, int epoch) {
        try {
            repository.insert(position(worldId, chunk, item.getPublicData(), epoch)
                    .id(storedWorldId(worldId) + "/" + TypeUtil.toStringWorldCoord(place) + "/" + epoch)
                    .tombstone(true)
                    .build());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    private static WItemPosition.WItemPositionBuilder position(
            WorldId worldId, String chunk, ItemBlockRef item, int epoch) {
        Instant now = Instant.now();
        return WItemPosition.builder()
                .worldId(storedWorldId(worldId))
                .itemId(item.getName())
                .chunk(chunk)
                .publicData(item)
                .epoches(new ArrayList<>(List.of(epoch)))
                .createdAt(now)
                .updatedAt(now);
    }

    private static boolean isAt(WItemPosition item, Vector3Int position) {
        return item.getPublicData() != null
                && item.getPublicData().getPosition() != null
                && position.equals(item.blockPosition());
    }

    private String chunkKey(WorldId worldId, Vector3Int position) {
        return worldService
                .getByWorldId(worldId.toBaseWorldId().getId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId))
                .getChunkKey(position.getX(), position.getZ());
    }

    /** Players change their instance only, editors change the base world. */
    private static boolean isPlayerInstance(WorldId worldId) {
        return worldId.isInstance() && !worldId.isEditorInstance();
    }

    private static String storedWorldId(WorldId worldId) {
        return isPlayerInstance(worldId)
                ? worldId.getId()
                : worldId.toBaseWorldId().getId();
    }

    private static void requireNoCollection(WorldId worldId) {
        if (worldId.isCollection()) {
            throw new IllegalArgumentException("WItemPosition cannot be in a collection");
        }
    }

    /**
     * Delete all item positions for a world (used for instance cleanup).
     */
    @Transactional
    public void deleteByWorldId(String worldId) {
        repository.deleteByWorldId(worldId);
        log.info("Deleted all item positions for worldId={}", worldId);
    }

    /**
     * Delete ALL item positions of a world. Owner-level bulk operation so callers
     * do not touch the WItemPosition repository directly (data ownership).
     *
     * @param worldId World identifier
     * @return number of deleted item positions
     */
    @Transactional
    public int deleteAllByWorldId(String worldId) {
        List<WItemPosition> itemPositions = repository.findByWorldId(worldId);
        repository.deleteAll(itemPositions);
        log.info("Deleted {} item positions for world {}", itemPositions.size(), worldId);
        return itemPositions.size();
    }

    /**
     * Duplicate ALL item positions from a source world into a target world.
     * Owner-level bulk operation so callers do not touch the WItemPosition
     * repository directly (data ownership).
     *
     * @param sourceWorldId Source world identifier
     * @param targetWorldId Target world identifier
     * @return number of duplicated item positions
     */
    @Transactional
    public int duplicateToWorld(String sourceWorldId, String targetWorldId) {
        List<WItemPosition> sourceItemPositions = repository.findByWorldId(sourceWorldId);
        int duplicatedCount = 0;
        for (WItemPosition sourceItemPosition : sourceItemPositions) {
            // A unique item can lie at one place only
            String itemId = itemService.copy(WorldId.unchecked(targetWorldId), sourceItemPosition.getItemId());
            if (sourceItemPosition.getPublicData() != null)
                sourceItemPosition.getPublicData().setName(itemId);
            WItemPosition targetItemPosition = WItemPosition.builder()
                    .worldId(targetWorldId)
                    .itemId(itemId)
                    .chunk(sourceItemPosition.getChunk())
                    .publicData(sourceItemPosition.getPublicData())
                    .epoches(
                            sourceItemPosition.getEpoches() == null
                                    ? new ArrayList<>()
                                    : new ArrayList<>(sourceItemPosition.getEpoches()))
                    .enabled(sourceItemPosition.isEnabled())
                    .build();
            targetItemPosition.touchCreate();
            repository.save(targetItemPosition);
            duplicatedCount++;
        }
        log.info("Duplicated {} item positions from world {} to {}", duplicatedCount, sourceWorldId, targetWorldId);
        return duplicatedCount;
    }

    /**
     * Distinct world IDs that have item positions (owner-level; avoids callers
     * querying the WItemPosition collection directly).
     *
     * @return list of distinct world identifiers
     */
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WItemPosition.class, String.class);
    }

    // ==================== EPOCH MANAGEMENT (data ownership) ====================

    /**
     * Validate epoch consistency for this world's item-position documents.
     */
    public EpochProcessResult validateEpochs(String worldId, List<WEpochMeta> epochMetas) {
        return EpochArrayHelper.validate(mongoTemplate, WItemPosition.class, "item_position", worldId, epochMetas);
    }

    /**
     * Propagate a new epoch by copying it into documents that hold the source epoch.
     */
    public EpochProcessResult createEpoch(String worldId, int sourceEpoch, int newEpoch) {
        return EpochArrayHelper.create(
                mongoTemplate, WItemPosition.class, "item_position", worldId, sourceEpoch, newEpoch);
    }

    /**
     * Remove an epoch from all of this world's item-position documents.
     */
    public EpochProcessResult deleteEpoch(String worldId, int epoch) {
        return EpochArrayHelper.delete(mongoTemplate, WItemPosition.class, "item_position", worldId, epoch);
    }

    /**
     * Repair duplicate WItemPosition entries (unique: worldId + itemId + position + epochs).
     * Owner-level operation so callers do not access the WItemPosition collection
     * directly (data ownership). Matches the raw worldId exactly.
     *
     * @param worldId World identifier (raw stored worldId)
     * @return neutral repair result with duplicate counts
     */
    public DuplicateRepairResult repairDuplicates(String worldId) {
        return DuplicateRepairHelper.repairDuplicates(
                mongoTemplate, WItemPosition.class, "itemposition", worldId, doc -> {
                    Document position = positionOf(doc);
                    return position == null
                            ? null
                            : String.join(
                                    "|",
                                    doc.getString("worldId"),
                                    doc.getString("itemId"),
                                    position.toJson(),
                                    String.valueOf(doc.getList("epoches", Integer.class)));
                });
    }

    // ==================== SYNC DOCUMENT FACADE ====================
    // Raw org.bson.Document access for the SYNC cluster (world-control). Keeps
    // data ownership with this service while preserving the raw-document
    // behavior sync requires: _class fields stay untouched and schema
    // migration is applied externally on the raw JSON. worldId is matched
    // exactly as stored.

    /**
     * Export all item position documents of a world as raw MongoDB Documents.
     */
    @Transactional(readOnly = true)
    public List<Document> exportDocuments(String worldId) {
        String collectionName = mongoTemplate.getCollectionName(WItemPosition.class);
        return mongoTemplate.find(new Query(Criteria.where("worldId").is(worldId)), Document.class, collectionName);
    }

    /**
     * Find the stored item position document with the same place (world, position and epoch) as this one.
     */
    @Transactional(readOnly = true)
    public Optional<Document> findDocumentAtSamePlace(Document doc) {
        Document position = positionOf(doc);
        if (position == null) {
            return Optional.empty();
        }
        // Items without an epoch were stored before there were epochs
        List<Object> epoches = new ArrayList<>(doc.getList("epoches", Object.class, List.of()));
        epoches.add(null);
        epoches.add(List.of());
        Query query = new Query(Criteria.where("worldId")
                .is(doc.getString("worldId"))
                .and("publicData.position.x")
                .is(position.get("x"))
                .and("publicData.position.y")
                .is(position.get("y"))
                .and("publicData.position.z")
                .is(position.get("z"))
                .and("epoches")
                .in(epoches));
        String collectionName = mongoTemplate.getCollectionName(WItemPosition.class);
        return Optional.ofNullable(mongoTemplate.findOne(query, Document.class, collectionName));
    }

    /**
     * Upsert a raw item position document: reuse the {@code _id} of the document at the same place when there is
     * one, otherwise let MongoDB assign a new one.
     */
    @Transactional
    public Document upsertDocument(Document doc) {
        Optional<Document> existing = findDocumentAtSamePlace(doc);
        doc.remove("_id");
        existing.ifPresent(found -> doc.put("_id", found.get("_id")));
        return mongoTemplate.save(doc, mongoTemplate.getCollectionName(WItemPosition.class));
    }

    private static Document positionOf(Document doc) {
        Document publicData = doc.get("publicData", Document.class);
        return publicData == null ? null : publicData.get("position", Document.class);
    }

    /**
     * Delete an item position document by its raw MongoDB {@code _id}.
     */
    @Transactional
    public void deleteDocumentById(Object id) {
        String collectionName = mongoTemplate.getCollectionName(WItemPosition.class);
        mongoTemplate.remove(new Query(Criteria.where("_id").is(id)), collectionName);
    }
}
