package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.world.shared.redis.BlockStatusPublisher;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for managing WProgress entities.
 * Provides business logic for player progress tracking including quests, achievements, and skills.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WProgressService {

    private final WProgressRepository repository;
    private final MongoTemplate mongoTemplate;
    private final BlockStatusPublisher blockStatusPublisher;

    /**
     * Find all progress entries for a world.
     */
    @Transactional(readOnly = true)
    public List<WProgress> findByWorldId(String worldId) {
        return repository.findByWorldId(worldId);
    }

    /**
     * Find a specific progress entry by ID.
     */
    @Transactional(readOnly = true)
    public Optional<WProgress> findById(String id) {
        return repository.findById(id);
    }

    /**
     * Find a progress entry by its progressId.
     */
    @Transactional(readOnly = true)
    public Optional<WProgress> findByProgressId(String progressId) {
        return repository.findByProgressId(progressId);
    }

    /**
     * Find all progress entries for a player in a world.
     */
    @Transactional(readOnly = true)
    public List<WProgress> findByWorldIdAndPlayerId(String worldId, String playerId) {
        return repository.findByWorldIdAndPlayerId(worldId, playerId);
    }

    /**
     * Find all progress entries for a player in a world with a specific type.
     */
    @Transactional(readOnly = true)
    public List<WProgress> findByWorldIdAndPlayerIdAndType(String worldId, String playerId, String type) {
        return repository.findByWorldIdAndPlayerIdAndType(worldId, playerId, type);
    }

    /**
     * Find all progress entries for a player in a world for a specific quest.
     */
    @Transactional(readOnly = true)
    public List<WProgress> findByWorldIdAndPlayerIdAndQuest(String worldId, String playerId, String quest) {
        return repository.findByWorldIdAndPlayerIdAndQuest(worldId, playerId, quest);
    }

    /**
     * Find a specific progress entry by world, player, type, and quest.
     */
    @Transactional(readOnly = true)
    public Optional<WProgress> findByWorldIdAndPlayerIdAndTypeAndQuest(
            String worldId, String playerId, String type, String quest) {
        return repository.findFirstByWorldIdAndPlayerIdAndTypeAndQuestOrderByUpdatedAtDesc(
                worldId, playerId, type, quest);
    }

    /**
     * Find block-status progress entries for a world and a list of chunk keys.
     * Returns a map: chunkKey -> progressData (block coordinates -> status).
     */
    @Transactional(readOnly = true)
    public Map<String, Map<String, Object>> findBlockStatusForChunks(String worldId, List<String> chunkKeys) {
        List<WProgress> entries = repository.findByWorldIdAndTypeAndQuestIn(worldId, "block-status", chunkKeys);
        Map<String, Map<String, Object>> result = new java.util.HashMap<>();
        for (WProgress entry : entries) {
            if (entry.getProgressData() != null && !entry.getProgressData().isEmpty()) {
                result.put(entry.getQuest(), entry.getProgressData());
            }
        }
        return result;
    }

    /**
     * Create or update a progress entry.
     * If a matching entry (worldId + playerId + type + quest) exists, it is updated.
     * Otherwise a new entry is created.
     */
    @Transactional
    public WProgress save(
            String worldId, String playerId, String type, String quest, Map<String, Object> progressData) {
        return save(worldId, playerId, type, quest, null, progressData);
    }

    /**
     * Create or update a progress entry with title.
     * If a matching entry (worldId + playerId + type + quest) exists, it is updated.
     * Otherwise a new entry is created.
     */
    @Transactional
    public WProgress save(
            String worldId,
            String playerId,
            String type,
            String quest,
            String title,
            Map<String, Object> progressData) {
        if (worldId == null || worldId.isBlank()) {
            throw new IllegalArgumentException("worldId is required");
        }
        if (playerId == null || playerId.isBlank()) {
            throw new IllegalArgumentException("playerId is required");
        }
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("type is required");
        }

        // The latest one, should there be more than one of older versions
        Query query = new Query(Criteria.where("worldId")
                        .is(worldId)
                        .and("playerId")
                        .is(playerId)
                        .and("type")
                        .is(type)
                        .and("quest")
                        .is(quest))
                .with(Sort.by(Sort.Direction.DESC, "updatedAt"));
        Instant now = Instant.now();
        Update update = new Update()
                .set("progressData", progressData)
                .set("updatedAt", now)
                .setOnInsert("_id", entryId(worldId, playerId, type, quest))
                .setOnInsert("progressId", UUID.randomUUID().toString())
                .setOnInsert("createdAt", now);
        if (title != null) {
            update.set("title", title);
        }
        FindAndModifyOptions options =
                FindAndModifyOptions.options().upsert(true).returnNew(true);
        WProgress saved;
        try {
            saved = mongoTemplate.findAndModify(query, update, options, WProgress.class);
        } catch (DuplicateKeyException e) {
            log.debug("Progress inserted concurrently, retrying as update: {}", query);
            saved = mongoTemplate.findAndModify(query, update, options, WProgress.class);
        }
        log.debug("Saved progress: worldId={}, playerId={}, type={}, quest={}", worldId, playerId, type, quest);
        return saved;
    }

    /**
     * The same entry has the same id, so it can not be created twice, e.g. by a double click. Entries of older
     * versions have another one.
     */
    private static String entryId(String worldId, String playerId, String type, String quest) {
        return String.join("|", worldId, playerId, type, StringUtils.defaultString(quest));
    }

    // --- Atomic MongoTemplate operations on progressData ---

    /**
     * Atomically set a single key in progressData.
     *
     * @param progressId WProgress.progressId (UUID)
     * @param key        the key to set
     * @param value      the value to set
     * @return true if the update was applied
     */
    public boolean setProgressDataValue(String progressId, String key, Object value) {
        Query query = new Query(Criteria.where("progressId").is(progressId));
        Update update = new Update().set("progressData." + key, value).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        if (result.getModifiedCount() > 0) {
            return true;
        }
        log.warn("setProgressDataValue failed: progressId={}, key={}", progressId, key);
        return false;
    }

    /**
     * Atomically set multiple keys in progressData.
     * Existing keys not in the map are preserved.
     *
     * @param progressId WProgress.progressId (UUID)
     * @param values     key-value pairs to set
     * @return true if the update was applied
     */
    public boolean setProgressDataValues(String progressId, Map<String, Object> values) {
        Query query = new Query(Criteria.where("progressId").is(progressId));
        Update update = new Update().set("updatedAt", Instant.now());

        for (var entry : values.entrySet()) {
            update.set("progressData." + entry.getKey(), entry.getValue());
        }

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        if (result.getModifiedCount() > 0) {
            return true;
        }
        log.warn("setProgressDataValues failed: progressId={}", progressId);
        return false;
    }

    /**
     * Atomically remove a key from progressData.
     *
     * @param progressId WProgress.progressId (UUID)
     * @param key        the key to remove
     * @return true if the update was applied
     */
    public boolean removeProgressDataValue(String progressId, String key) {
        Query query = new Query(Criteria.where("progressId")
                .is(progressId)
                .and("progressData." + key)
                .exists(true));
        Update update = new Update().unset("progressData." + key).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        if (result.getModifiedCount() > 0) {
            return true;
        }
        log.warn("removeProgressDataValue failed: progressId={}, key={}", progressId, key);
        return false;
    }

    /**
     * Atomically increment a numeric value in progressData.
     *
     * @param progressId WProgress.progressId (UUID)
     * @param key        the key to increment
     * @param delta      amount to add (can be negative)
     * @return true if the update was applied
     */
    public boolean incProgressDataValue(String progressId, String key, int delta) {
        Query query = new Query(Criteria.where("progressId").is(progressId));
        Update update = new Update().inc("progressData." + key, delta).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        if (result.getModifiedCount() > 0) {
            return true;
        }
        log.warn("incProgressDataValue failed: progressId={}, key={}, delta={}", progressId, key, delta);
        return false;
    }

    /**
     * Atomically replace the entire progressData map.
     *
     * @param progressId   MongoDB document id
     * @param progressData the new progressData
     * @return true if the update was applied
     */
    public boolean replaceProgressData(String progressId, Map<String, Object> progressData) {
        Query query = new Query(Criteria.where("progressId").is(progressId));
        Update update = new Update().set("progressData", progressData).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        if (result.getModifiedCount() > 0) {
            return true;
        }
        log.warn("replaceProgressData failed: progressId={}", progressId);
        return false;
    }

    // --- Block status operations (type="block-status", quest=chunkKey) ---

    private static final String BLOCK_STATUS_TYPE = "block-status";
    private static final String BLOCK_STATUS_PLAYER = "world";

    /**
     * Atomically set a block status entry for a chunk.
     * Creates the WProgress document if it doesn't exist (upsert).
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey Block identifier (block id or world coordinates "x,y,z")
     * @param status   Status value (e.g. "open", "closed")
     */
    public void setBlockStatus(String worldId, String chunkKey, String blockKey, String status) {
        Update update = chunkDocumentInsert(worldId, chunkKey, BLOCK_STATUS_TYPE)
                .set("progressData." + blockKey, status)
                .set("updatedAt", Instant.now());

        upsertChunkDocument(worldId, chunkKey, BLOCK_STATUS_TYPE, update);
        blockStatusPublisher.publishStatusChange(worldId, chunkKey, blockKey, status);
        log.debug("Set block status: worldId={}, chunk={}, block={}, status={}", worldId, chunkKey, blockKey, status);
    }

    /**
     * Criteria selecting the shared chunk document of one chunk and type.
     * Shared documents carry {@link #BLOCK_STATUS_PLAYER} as playerId and the chunk key as quest.
     */
    private Criteria chunkCriteria(String worldId, String chunkKey, String type) {
        return Criteria.where("worldId")
                .is(worldId)
                .and("playerId")
                .is(BLOCK_STATUS_PLAYER)
                .and("type")
                .is(type)
                .and("quest")
                .is(chunkKey);
    }

    /**
     * The setOnInsert part shared by all upserts creating a shared chunk document.
     */
    private Update chunkDocumentInsert(String worldId, String chunkKey, String type) {
        return new Update()
                .setOnInsert("worldId", worldId)
                .setOnInsert("playerId", BLOCK_STATUS_PLAYER)
                .setOnInsert("type", type)
                .setOnInsert("quest", chunkKey)
                .setOnInsert("progressId", UUID.randomUUID().toString())
                .setOnInsert("createdAt", Instant.now());
    }

    /**
     * Upsert a shared chunk document.
     *
     * The unique index created by {@link WProgressIndexInitializer} makes a concurrent insert of
     * the same chunk document fail instead of producing a second one. The retry then sees the
     * document the winner inserted and turns the upsert into a plain update.
     */
    private void upsertChunkDocument(String worldId, String chunkKey, String type, Update update) {
        Query query = new Query(chunkCriteria(worldId, chunkKey, type));
        try {
            mongoTemplate.upsert(query, update, WProgress.class);
        } catch (DuplicateKeyException e) {
            log.debug(
                    "Chunk document inserted concurrently, retrying as update: worldId={}, chunk={}, type={}",
                    worldId,
                    chunkKey,
                    type);
            mongoTemplate.upsert(query, update, WProgress.class);
        }
    }

    /**
     * Atomically claim a block status: the status is only set if the block does not carry it yet.
     *
     * Used for exclusive interactions like collecting, where two players must not both succeed
     * on the same block. Publishes the change like {@link #setBlockStatus} when the claim wins.
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey Block identifier (block id or world coordinates "x,y,z")
     * @param status   Status value to claim (e.g. "empty")
     * @return true if this caller set the status, false if the block already carried it
     */
    public boolean claimBlockStatus(String worldId, String chunkKey, String blockKey, String status) {
        // Ensure the chunk document exists, so the conditional claim below can never insert one:
        // an upsert always inserts when its condition doesn't match and would hand the claim to
        // every caller at once.
        upsertChunkDocument(
                worldId,
                chunkKey,
                BLOCK_STATUS_TYPE,
                chunkDocumentInsert(worldId, chunkKey, BLOCK_STATUS_TYPE).setOnInsert("updatedAt", Instant.now()));

        // "ne" also matches a missing key, so the first claimer wins and later ones fail
        Query claimQuery = new Query(chunkCriteria(worldId, chunkKey, BLOCK_STATUS_TYPE)
                .and("progressData." + blockKey)
                .ne(status));
        Update claimUpdate =
                new Update().set("progressData." + blockKey, status).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(claimQuery, claimUpdate, WProgress.class);
        if (result.getModifiedCount() == 0) {
            log.debug(
                    "Block status already claimed: worldId={}, chunk={}, block={}, status={}",
                    worldId,
                    chunkKey,
                    blockKey,
                    status);
            return false;
        }

        blockStatusPublisher.publishStatusChange(worldId, chunkKey, blockKey, status);
        log.debug(
                "Claimed block status: worldId={}, chunk={}, block={}, status={}", worldId, chunkKey, blockKey, status);
        return true;
    }

    /**
     * Atomically remove a block status entry from a chunk.
     * Does nothing if the WProgress document or key doesn't exist.
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey Block identifier (block id or world coordinates "x,y,z")
     */
    public void removeBlockStatus(String worldId, String chunkKey, String blockKey) {
        Query query = new Query(chunkCriteria(worldId, chunkKey, BLOCK_STATUS_TYPE)
                .and("progressData." + blockKey)
                .exists(true));
        Update update = new Update().unset("progressData." + blockKey).set("updatedAt", Instant.now());

        mongoTemplate.updateFirst(query, update, WProgress.class);
        blockStatusPublisher.publishStatusChange(worldId, chunkKey, blockKey, null);
        log.debug("Removed block status: worldId={}, chunk={}, block={}", worldId, chunkKey, blockKey);
    }

    /**
     * Atomically remove a block status entry, but only if the block still carries the expected
     * status. Protects a status somebody else set in the meantime from being wiped by a late
     * reset, and publishes the removal only when it actually happened.
     *
     * @param worldId        World identifier
     * @param chunkKey       Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey       Block identifier (block id or world coordinates "x,y,z")
     * @param expectedStatus Status the block must still carry
     * @return true if the status was removed
     */
    public boolean claimRemoveBlockStatus(String worldId, String chunkKey, String blockKey, String expectedStatus) {
        Query query = new Query(chunkCriteria(worldId, chunkKey, BLOCK_STATUS_TYPE)
                .and("progressData." + blockKey)
                .is(expectedStatus));
        Update update = new Update().unset("progressData." + blockKey).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        if (result.getModifiedCount() == 0) {
            log.debug(
                    "Block status changed before the reset, keeping it: worldId={}, chunk={}, block={}, expected={}",
                    worldId,
                    chunkKey,
                    blockKey,
                    expectedStatus);
            return false;
        }

        blockStatusPublisher.publishStatusChange(worldId, chunkKey, blockKey, null);
        log.debug("Removed claimed block status: worldId={}, chunk={}, block={}", worldId, chunkKey, blockKey);
        return true;
    }

    /**
     * Delete block status documents of a world that no longer hold any entry.
     *
     * @param worldId World identifier
     * @return number of deleted documents
     */
    public int deleteEmptyBlockStatuses(String worldId) {
        return deleteEmptyChunkDocuments(worldId, BLOCK_STATUS_TYPE);
    }

    // --- Block cooldown operations (type="block-cooldown", quest=chunkKey) ---

    private static final String BLOCK_COOLDOWN_TYPE = "block-cooldown";
    private static final String COOLDOWN_EXPIRES_AT = "expiresAt";
    private static final String COOLDOWN_STATUS = "status";

    /**
     * Set or refresh the cooldown of a single block.
     * Creates the WProgress document if it doesn't exist (upsert).
     *
     * The entry is a pending marker for world-life: once expired, world-life resets the
     * block status and removes the entry. It does not change the block status by itself.
     * The status is stored alongside the expiry so the reset can verify that the block still
     * carries the status this cooldown belongs to.
     *
     * @param worldId   World identifier
     * @param chunkKey  Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey  Block identifier (block id or world coordinates "x,y,z")
     * @param expiresAt Epoch millis after which the cooldown is over
     * @param status    Block status set for this cooldown (e.g. "empty")
     */
    public void setBlockCooldown(String worldId, String chunkKey, String blockKey, long expiresAt, String status) {
        Document value = new Document(COOLDOWN_EXPIRES_AT, expiresAt).append(COOLDOWN_STATUS, status);
        Update update = chunkDocumentInsert(worldId, chunkKey, BLOCK_COOLDOWN_TYPE)
                .set("progressData." + blockKey, value)
                .set("updatedAt", Instant.now());

        upsertChunkDocument(worldId, chunkKey, BLOCK_COOLDOWN_TYPE, update);
        log.debug(
                "Set block cooldown: worldId={}, chunk={}, block={}, expiresAt={}, status={}",
                worldId,
                chunkKey,
                blockKey,
                expiresAt,
                status);
    }

    /**
     * Remove a pending block cooldown without resetting the block status.
     * Used to roll back a collect that claimed the block but could not hand out its reward.
     *
     * @param worldId  World identifier
     * @param chunkKey Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey Block identifier (block id or world coordinates "x,y,z")
     */
    public void removeBlockCooldown(String worldId, String chunkKey, String blockKey) {
        Query query = new Query(chunkCriteria(worldId, chunkKey, BLOCK_COOLDOWN_TYPE)
                .and("progressData." + blockKey)
                .exists(true));
        Update update = new Update().unset("progressData." + blockKey).set("updatedAt", Instant.now());

        mongoTemplate.updateFirst(query, update, WProgress.class);
        log.debug("Removed block cooldown: worldId={}, chunk={}, block={}", worldId, chunkKey, blockKey);
    }

    /**
     * Find the block cooldowns of a world that expired at or before the given point in time.
     *
     * Entries that carry no readable expiry are reported as expired (expiresAt 0), so a broken
     * value is cleaned up by the next sweep instead of piling up forever.
     *
     * @param worldId World identifier
     * @param now     Epoch millis to compare the expiry against
     * @return expired cooldowns, may be empty
     */
    @Transactional(readOnly = true)
    public List<WBlockCooldown> findExpiredBlockCooldowns(String worldId, long now) {
        List<WProgress> entries =
                repository.findByWorldIdAndPlayerIdAndType(worldId, BLOCK_STATUS_PLAYER, BLOCK_COOLDOWN_TYPE);
        List<WBlockCooldown> expired = new ArrayList<>();
        for (WProgress entry : entries) {
            if (entry.getProgressData() == null) continue;
            for (var blockEntry : entry.getProgressData().entrySet()) {
                WBlockCooldown cooldown = toBlockCooldown(entry.getQuest(), blockEntry.getKey(), blockEntry.getValue());
                if (cooldown.expiresAt() <= now) expired.add(cooldown);
            }
        }
        return expired;
    }

    /**
     * Read one stored cooldown value. Accepts the documented {expiresAt, status} form as well as
     * a bare expiry number, which is what entries written before the status was stored look like.
     */
    private WBlockCooldown toBlockCooldown(String chunkKey, String blockKey, Object value) {
        if (value instanceof Map<?, ?> map) {
            long expiresAt = map.get(COOLDOWN_EXPIRES_AT) instanceof Number number ? number.longValue() : 0L;
            String status = map.get(COOLDOWN_STATUS) instanceof String s ? s : null;
            return new WBlockCooldown(chunkKey, blockKey, expiresAt, status);
        }
        if (value instanceof Number number) {
            return new WBlockCooldown(chunkKey, blockKey, number.longValue(), null);
        }
        log.warn(
                "Unreadable block cooldown value, treating it as expired: chunk={}, block={}, value={}",
                chunkKey,
                blockKey,
                value);
        return new WBlockCooldown(chunkKey, blockKey, 0L, null);
    }

    /**
     * Atomically claim an expired block cooldown entry by removing it.
     *
     * The removal only succeeds if the stored expiry still equals the expected value, so a
     * cooldown that was refreshed in the meantime is never dropped and only one pod wins the
     * claim when multiple world-life pods sweep the same world.
     *
     * @param worldId   World identifier
     * @param chunkKey  Chunk key (e.g. "1:2"), stored as quest
     * @param blockKey  Block identifier (block id or world coordinates "x,y,z")
     * @param expiresAt Expiry value the caller has read
     * @return true if this caller removed the entry and is responsible for resetting the block
     */
    public boolean claimExpiredBlockCooldown(String worldId, String chunkKey, String blockKey, long expiresAt) {
        // The second branch matches entries written before the status was stored alongside the expiry
        Query query = new Query(chunkCriteria(worldId, chunkKey, BLOCK_COOLDOWN_TYPE)
                .andOperator(new Criteria()
                        .orOperator(
                                Criteria.where("progressData." + blockKey + "." + COOLDOWN_EXPIRES_AT)
                                        .is(expiresAt),
                                Criteria.where("progressData." + blockKey).is(expiresAt))));
        Update update = new Update().unset("progressData." + blockKey).set("updatedAt", Instant.now());

        var result = mongoTemplate.updateFirst(query, update, WProgress.class);
        return result.getModifiedCount() > 0;
    }

    /**
     * Delete block cooldown documents of a world that no longer hold any entry.
     *
     * @param worldId World identifier
     * @return number of deleted documents
     */
    public int deleteEmptyBlockCooldowns(String worldId) {
        return deleteEmptyChunkDocuments(worldId, BLOCK_COOLDOWN_TYPE);
    }

    /**
     * Delete shared chunk documents of a world whose progressData ran empty. Both block statuses
     * and block cooldowns leave an empty document behind once their last entry was removed.
     */
    private int deleteEmptyChunkDocuments(String worldId, String type) {
        Query query = new Query(Criteria.where("worldId")
                .is(worldId)
                .and("playerId")
                .is(BLOCK_STATUS_PLAYER)
                .and("type")
                .is(type)
                .and("progressData")
                .is(new Document()));

        var result = mongoTemplate.remove(query, WProgress.class);
        return (int) result.getDeletedCount();
    }

    // --- Entity cooldown operations (type="entity-cooldown", quest=name of the entity) ---

    private static final String ENTITY_COOLDOWN_TYPE = "entity-cooldown";
    private static final String ENTITY_EXPIRES_AT = "progressData." + COOLDOWN_EXPIRES_AT;

    /**
     * Atomically claim an entity until a point in time, e.g. a sheep that was shorn. Only one caller gets it, the
     * others have to wait until the claim is expired. World-life deletes expired claims.
     *
     * @param now       epoch millis, claims up to it are expired
     * @param expiresAt epoch millis after which it can be claimed again
     * @return false if it is claimed already
     */
    public boolean claimEntityCooldown(String worldId, String entityName, long now, long expiresAt) {
        Query expired = new Query(chunkCriteria(worldId, entityName, ENTITY_COOLDOWN_TYPE)
                .and(ENTITY_EXPIRES_AT)
                .lte(now));
        Update renewal = new Update().set(ENTITY_EXPIRES_AT, expiresAt).set("updatedAt", Instant.now());
        if (mongoTemplate.updateFirst(expired, renewal, WProgress.class).getModifiedCount() > 0) {
            return true;
        }
        Update insert = chunkDocumentInsert(worldId, entityName, ENTITY_COOLDOWN_TYPE)
                .setOnInsert(ENTITY_EXPIRES_AT, expiresAt)
                .setOnInsert("updatedAt", Instant.now());
        try {
            return mongoTemplate
                            .upsert(
                                    new Query(chunkCriteria(worldId, entityName, ENTITY_COOLDOWN_TYPE)),
                                    insert,
                                    WProgress.class)
                            .getUpsertedId()
                    != null;
        } catch (DuplicateKeyException e) {
            log.debug("Entity claimed concurrently: worldId={}, entity={}", worldId, entityName);
            return false;
        }
    }

    /** Give an entity back that was claimed, but could not hand out its reward. */
    public void removeEntityCooldown(String worldId, String entityName) {
        mongoTemplate.remove(new Query(chunkCriteria(worldId, entityName, ENTITY_COOLDOWN_TYPE)), WProgress.class);
    }

    /**
     * @param now epoch millis to compare the expiry against
     * @return number of deleted claims
     */
    public int deleteExpiredEntityCooldowns(String worldId, long now) {
        Query query = new Query(Criteria.where("worldId")
                .is(worldId)
                .and("playerId")
                .is(BLOCK_STATUS_PLAYER)
                .and("type")
                .is(ENTITY_COOLDOWN_TYPE)
                .and(ENTITY_EXPIRES_AT)
                .lte(now));
        return (int) mongoTemplate.remove(query, WProgress.class).getDeletedCount();
    }

    /**
     * Delete a specific progress entry.
     */
    @Transactional
    public boolean delete(String id) {
        return repository
                .findById(id)
                .map(progress -> {
                    repository.delete(progress);
                    log.debug("Deleted progress: id={}", id);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Delete all progress for a player in a world.
     */
    @Transactional
    public void deleteByWorldIdAndPlayerId(String worldId, String playerId) {
        repository.deleteByWorldIdAndPlayerId(worldId, playerId);
        log.debug("Deleted all progress: worldId={}, playerId={}", worldId, playerId);
    }

    /**
     * Delete all progress for a world (used for instance cleanup).
     */
    @Transactional
    public void deleteByWorldId(String worldId) {
        repository.deleteByWorldId(worldId);
        log.info("Deleted all progress for worldId={}", worldId);
    }

    /**
     * Delete all progress entries for a world and return the number of removed documents.
     * Used by world-resource cleanup which needs the deleted count for reporting.
     *
     * @param worldId World identifier
     * @return number of deleted progress entries
     */
    @Transactional
    public int deleteAllByWorldId(String worldId) {
        var result = mongoTemplate.remove(new Query(Criteria.where("worldId").is(worldId)), WProgress.class);
        long deleted = result.getDeletedCount();
        log.info("Deleted {} progress entries for worldId={}", deleted, worldId);
        return (int) deleted;
    }

    /**
     * Return all distinct worldIds that have at least one progress entry.
     * Used to enumerate worlds known to the progress subsystem.
     *
     * @return list of distinct worldIds
     */
    @Transactional(readOnly = true)
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WProgress.class, String.class);
    }
}
