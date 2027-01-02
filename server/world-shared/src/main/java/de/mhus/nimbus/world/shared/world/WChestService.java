package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.region.ItemIds;
import de.mhus.nimbus.world.shared.region.RItemService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for managing WChest entities.
 * Provides business logic for chest operations including creation, retrieval, and item management.
 * Supports COW (Copy-on-Write) for instance worlds: base world chests are copied to the instance
 * layer on first write, so mutations never affect the base world.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WChestService {

    private final WChestRepository repository;
    private final MongoTemplate mongoTemplate;
    private final RItemService itemService;

    // ===== Read operations (COW-aware) =====

    /**
     * Find chest by worldId and name.
     * COW-aware: for instance worlds, checks instance layer first, then base world.
     * Falls back to region collection worldId (@region:regionId) for bank/transfer chests.
     */
    @Transactional(readOnly = true)
    public Optional<WChest> getByWorldIdAndName(String worldId, String name) {
        var parsedWorldId = WorldId.of(worldId).orElse(null);

        // For player instance worlds (not editor): check instance layer first, then base world (COW)
        if (parsedWorldId != null && parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            var instanceEntry = repository.findByWorldIdAndName(worldId, name).orElse(null);
            var baseEntry = repository
                    .findByWorldIdAndName(parsedWorldId.toBaseWorldId().getId(), name)
                    .orElse(null);
            return Optional.ofNullable(CowUtil.findOne(instanceEntry, baseEntry));
        }

        // Editor instances and base worlds: lookup by base worldId
        String lookupWorldId = (parsedWorldId != null && parsedWorldId.isEditorInstance())
                ? parsedWorldId.toBaseWorldId().getId()
                : worldId;
        var result = repository.findByWorldIdAndName(lookupWorldId, name);
        if (result.isPresent()) {
            return result;
        }
        // Fallback: try region collection worldId
        if (parsedWorldId != null && !parsedWorldId.isCollection()) {
            String regionWorldId = parsedWorldId.toRegionCollection().getId();
            return repository.findByWorldIdAndName(regionWorldId, name);
        }
        return result;
    }

    /**
     * Find all chests for a specific world.
     * COW-aware: for instance worlds, merges base world chests with instance overrides.
     */
    @Transactional(readOnly = true)
    public List<WChest> findByWorldId(String worldId) {
        var parsedWorldId = WorldId.of(worldId).orElse(null);
        // Player instances (not editor): COW merge
        if (parsedWorldId != null && parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            var baseList =
                    repository.findByWorldId(parsedWorldId.toBaseWorldId().getId());
            var instanceList = repository.findByWorldId(worldId);
            return CowUtil.merge(baseList, instanceList);
        }
        // Editor instances: lookup by base worldId
        String lookupWorldId = (parsedWorldId != null && parsedWorldId.isEditorInstance())
                ? parsedWorldId.toBaseWorldId().getId()
                : worldId;
        return repository.findByWorldId(lookupWorldId);
    }

    // ===== COW copy-on-write support =====

    /**
     * Ensure a COW copy exists for a chest in an instance world.
     * If the chest belongs to the base world, creates a deep copy in the instance layer.
     * If the chest already belongs to the instance (or is a region chest), returns it as-is.
     *
     * @param worldId The instance worldId (must be an instance)
     * @param chest The chest to ensure a copy for
     * @return The instance-layer chest (either existing or newly created copy)
     */
    @Transactional
    public WChest ensureCowCopy(String worldId, WChest chest) {
        var parsedWorldId = WorldId.of(worldId).orElse(null);

        // Not an instance world, editor instance, or chest is already in instance/region layer - no copy needed
        if (parsedWorldId == null || !parsedWorldId.isInstance() || parsedWorldId.isEditorInstance()) {
            return chest;
        }

        // Chest already belongs to this instance
        if (worldId.equals(chest.getWorldId())) {
            return chest;
        }

        // Chest is a region collection chest (bank/transfer) - not COW-managed
        var chestWorldId = WorldId.of(chest.getWorldId()).orElse(null);
        if (chestWorldId != null && chestWorldId.isCollection()) {
            return chest;
        }

        // Check if an instance copy already exists
        var existingCopy = repository.findByWorldIdAndName(worldId, chest.getName());
        if (existingCopy.isPresent()) {
            var copy = existingCopy.get();
            // Tombstone check: if tombstoned, the chest is "deleted" in this instance
            if (copy.isTombstone()) {
                log.warn("COW chest is tombstoned in instance: worldId={}, name={}", worldId, chest.getName());
                return copy;
            }
            return copy;
        }

        WChest copy = WChest.builder()
                .worldId(worldId)
                .name(chest.getName())
                .title(chest.getTitle())
                .description(chest.getDescription())
                .playerId(chest.getPlayerId())
                .type(chest.getType())
                .pin(chest.getPin())
                .capacity(chest.getCapacity())
                .keyId(chest.getKeyId())
                .lockPickingDifficulty(chest.getLockPickingDifficulty())
                .items(copyItems(parsedWorldId, chest.getItems()))
                .enabled(true)
                .build();
        copy.touchCreate();
        repository.save(copy);

        log.info(
                "COW copy created for chest: worldId={}, name={}, baseWorldId={}",
                worldId,
                chest.getName(),
                chest.getWorldId());
        return copy;
    }

    /**
     * Get a mutable chest for an instance world.
     * If the chest is from the base world, creates a COW copy first.
     * This is the entry point for all write operations on instance chests.
     *
     * @param worldId The worldId (can be instance or base)
     * @param name The chest name
     * @return The mutable chest (COW copy if needed), or empty if not found
     */
    @Transactional
    public Optional<WChest> getForWrite(String worldId, String name) {
        var chest = getByWorldIdAndName(worldId, name);
        if (chest.isEmpty()) return Optional.empty();
        return Optional.of(ensureCowCopy(worldId, chest.get()));
    }

    // ===== Bank/Transfer chests (region-level, not COW-affected) =====

    /**
     * Get or create the user's bank chest in a world.
     * Bank chests are stored at region level and not affected by COW.
     */
    @Transactional
    public WChest getOrCreateUserBankChest(String worldId, PlayerId playerId) {
        var parsedWorldId =
                WorldId.of(worldId).orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId));
        String regionWorldId = parsedWorldId.toRegionCollection().getId();
        String userId = playerId.getUserId();
        String playerIdStr = playerId.getId();

        // Try all combinations: regionWorldId and plain worldId x userId and playerId
        for (String wId : List.of(regionWorldId, worldId)) {
            for (String uId : List.of(playerIdStr, userId)) {
                var result = repository.findFirstByWorldIdAndPlayerIdAndType(wId, uId, WChest.ChestType.BANK);
                if (result.isPresent()) {
                    return result.get();
                }
            }
        }

        // No bank chest found - create one
        log.info("Creating bank chest for player: worldId={}, playerId={}", regionWorldId, playerIdStr);
        String name = "bank_" + playerIdStr.replace("@", "").replace(":", "_");
        WChest chest = WChest.builder()
                .worldId(regionWorldId)
                .name(name)
                .title("Bank")
                .playerId(playerIdStr)
                .type(WChest.ChestType.BANK)
                .capacity(10)
                .build();
        chest.touchCreate();
        return repository.save(chest);
    }

    /**
     * Get or create the user's transfer chest in a world.
     * Transfer chests are stored at region level and not affected by COW.
     */
    @Transactional
    public WChest getOrCreateUserTransferChest(String worldId, PlayerId playerId) {
        var parsedWorldId =
                WorldId.of(worldId).orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId));
        String regionWorldId = parsedWorldId.toRegionCollection().getId();
        String userId = playerId.getUserId();
        String playerIdStr = playerId.getId();

        for (String wId : List.of(regionWorldId, worldId)) {
            for (String uId : List.of(playerIdStr, userId)) {
                var result = repository.findFirstByWorldIdAndPlayerIdAndType(wId, uId, WChest.ChestType.TRANSFER);
                if (result.isPresent()) {
                    return result.get();
                }
            }
        }

        log.info("Creating transfer chest for player: worldId={}, playerId={}", regionWorldId, playerIdStr);
        String name = "transfer_" + playerIdStr.replace("@", "").replace(":", "_");
        WChest chest = WChest.builder()
                .worldId(regionWorldId)
                .name(name)
                .title("Transfer")
                .playerId(playerIdStr)
                .type(WChest.ChestType.TRANSFER)
                .capacity(10)
                .build();
        chest.touchCreate();
        return repository.save(chest);
    }

    // ===== Additional read operations =====

    /**
     * Find all chests for a specific player in a world.
     */
    @Transactional(readOnly = true)
    public List<WChest> findByWorldIdAndPlayerId(String worldId, String playerId) {
        return repository.findByWorldIdAndPlayerId(worldId, playerId);
    }

    /**
     * Find all chests of a specific type in a world.
     */
    @Transactional(readOnly = true)
    public List<WChest> findByWorldIdAndType(String worldId, WChest.ChestType type) {
        return repository.findByWorldIdAndType(worldId, type);
    }

    // ===== Create / Update / Delete =====

    /**
     * Create a new chest.
     */
    @Transactional
    public WChest createChest(
            String worldId, String name, String title, String description, String playerId, WChest.ChestType type) {
        if (repository.findByWorldIdAndName(worldId, name).isPresent()) {
            throw new IllegalStateException("Chest with name already exists in region: " + name);
        }
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isSharedCollection() || parsedWorldId.isPublicRegion()) {
            throw new IllegalArgumentException("WChest can't be in shared or public region");
        }

        WChest chest = WChest.builder()
                .worldId(worldId)
                .name(name)
                .title(title)
                .description(description)
                .playerId(playerId)
                .type(type)
                .build();
        chest.touchCreate();
        repository.save(chest);
        log.debug("Chest created: worldId={}, name={}, type={}", worldId, name, type);
        return chest;
    }

    /**
     * Update an existing chest.
     */
    @Transactional
    public Optional<WChest> updateChest(String chestId, java.util.function.Consumer<WChest> updater) {
        return repository.findById(chestId).map(existing -> {
            updater.accept(existing);
            existing.touchUpdate();
            repository.save(existing);
            log.debug("Chest updated: id={}", chestId);
            return existing;
        });
    }

    /**
     * Add an item to a chest, to the amount that is already there.
     *
     * @throws IllegalArgumentException if the chest does not exist or the unique item is already in it
     */
    public void addItem(String chestId, ItemRef itemRef) {
        checkAmount(itemRef.getItemId(), itemRef.getAmount());
        if (!putItem(chestId, itemRef)) {
            throw new IllegalArgumentException("Could not add item to chest: " + itemRef.getItemId());
        }
    }

    private static void checkAmount(String itemId, int amount) {
        if (ItemIds.isInstance(itemId) && amount != 1) {
            throw new IllegalArgumentException("A unique item exists only once: " + itemId);
        }
    }

    /**
     * Update the amount of an existing item in a chest.
     */
    public void updateItemAmount(String chestId, String itemId, int newAmount) {
        if (newAmount <= 0) {
            throw new IllegalArgumentException("Amount must be greater than 0. Use removeItem() to delete.");
        }
        checkAmount(itemId, newAmount);
        Update update = new Update().set("items.$.amount", newAmount).set("updatedAt", Instant.now());
        if (mongoTemplate
                        .updateFirst(entryOf(chestId, Criteria.where("itemId").is(itemId)), update, WChest.class)
                        .getMatchedCount()
                == 0) {
            throw new IllegalArgumentException("Item not found in chest: " + itemId);
        }
        log.info("Amount updated in chest: chestId={}, itemId={}, newAmount={}", chestId, itemId, newAmount);
    }

    /**
     * Remove an entry from a chest with everything that it holds. Only the first one if there are several.
     *
     * @return false if the item is not in the chest or its amount has changed meanwhile, nothing is removed then
     */
    public boolean removeItem(String chestId, String itemId) {
        return repository
                .findById(chestId)
                .flatMap(chest -> chest.getItems().stream()
                        .filter(item -> itemId.equals(item.getItemId()))
                        .findFirst())
                .flatMap(item -> takeItem(chestId, itemId, item.getAmount()))
                .isPresent();
    }

    // ===== Atomic MongoTemplate operations =====

    /**
     * Take an item out of a chest. Only what was really in the chest is taken, no matter how many players take from
     * it at the same time.
     * COW-safe: caller must pass the ID of a COW copy (from ensureCowCopy/getForWrite).
     *
     * @return what was taken, to put it somewhere else or back. Empty if there is not enough, nothing is taken then
     */
    public Optional<ItemRef> takeItem(String chestId, String itemId, int amount) {
        if (amount <= 0) return Optional.empty();
        Query enough = entryOf(
                chestId, Criteria.where("itemId").is(itemId).and("amount").gte(amount));
        Update update = new Update().inc("items.$.amount", -amount).set("updatedAt", Instant.now());
        WChest before = mongoTemplate.findAndModify(enough, update, WChest.class);
        if (before == null) {
            log.warn("Not enough in chest: chestId={}, itemId={}, amount={}", chestId, itemId, amount);
            return Optional.empty();
        }
        Criteria empty = Criteria.where("itemId").is(itemId).and("amount").lte(0);
        mongoTemplate.updateFirst(
                entryOf(chestId, empty), new Update().pull("items", empty.getCriteriaObject()), WChest.class);
        return before.getItems().stream()
                .filter(item -> itemId.equals(item.getItemId()) && item.getAmount() >= amount)
                .findFirst()
                .map(item -> ItemRef.builder()
                        .itemId(itemId)
                        .name(item.getName())
                        .texture(item.getTexture())
                        .amount(amount)
                        .build());
    }

    /**
     * Put an item into a chest, a stack is added to the one that is already there.
     * COW-safe: caller must pass the ID of a COW copy (from ensureCowCopy/getForWrite).
     *
     * @return false if the chest does not exist or the unique item is already in it
     */
    public boolean putItem(String chestId, ItemRef item) {
        if (item.getAmount() <= 0) return false;
        boolean stack = !ItemIds.isInstance(item.getItemId());
        if (stack && increaseItem(chestId, item)) return true;
        Query missing =
                new Query(Criteria.where("id").is(chestId).and("items.itemId").ne(item.getItemId()));
        Update update = new Update().push("items", item).set("updatedAt", Instant.now());
        if (mongoTemplate.updateFirst(missing, update, WChest.class).getModifiedCount() > 0) return true;
        // somebody else has put the first one into the chest meanwhile
        if (stack && increaseItem(chestId, item)) return true;
        log.warn("Could not put item into chest: chestId={}, itemId={}", chestId, item.getItemId());
        return false;
    }

    private boolean increaseItem(String chestId, ItemRef item) {
        Update update = new Update().inc("items.$.amount", item.getAmount()).set("updatedAt", Instant.now());
        return mongoTemplate
                        .updateFirst(
                                entryOf(chestId, Criteria.where("itemId").is(item.getItemId())), update, WChest.class)
                        .getModifiedCount()
                > 0;
    }

    private static Query entryOf(String chestId, Criteria entry) {
        return new Query(Criteria.where("id").is(chestId).and("items").elemMatch(entry));
    }

    // ===== Save / Delete =====

    /**
     * Save a chest (updates modification timestamp).
     */
    @Transactional
    public WChest save(WChest chest) {
        chest.touchUpdate();
        WorldId parsedWorldId = WorldId.of(chest.getWorldId()).orElseThrow();
        if (parsedWorldId.isSharedCollection() || parsedWorldId.isPublicRegion()) {
            throw new IllegalArgumentException("WChest can't be in shared or public region");
        }
        WChest saved = repository.save(chest);
        log.debug("Chest saved: id={}", chest.getId());
        return saved;
    }

    /**
     * Delete a chest by ID.
     */
    @Transactional
    public boolean deleteChestById(String chestId) {
        return repository
                .findById(chestId)
                .map(chest -> {
                    repository.delete(chest);
                    log.debug("Chest deleted: id={}", chestId);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Delete a chest by worldId and name.
     * COW-aware: for instance worlds, creates a tombstone instead of deleting the base chest.
     */
    @Transactional
    public void deleteChest(String worldId, String name) {
        WorldId parsedWorldId = WorldId.of(worldId).orElseThrow();
        if (parsedWorldId.isSharedCollection() || parsedWorldId.isPublicRegion()) {
            throw new IllegalArgumentException("WChest can't be in shared or public region");
        }

        // Resolve lookup worldId: editor instances use base world directly
        String lookupWorldId =
                parsedWorldId.isEditorInstance() ? parsedWorldId.toBaseWorldId().getId() : worldId;

        // Check for existing entry
        var directEntry = repository.findByWorldIdAndName(lookupWorldId, name);
        if (directEntry.isPresent()) {
            if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
                // Player instance copy exists: mark as tombstone
                WChest chest = directEntry.get();
                chest.setEnabled(false);
                chest.touchUpdate();
                repository.save(chest);
                log.debug("Chest tombstoned in instance: worldId={}, name={}", worldId, name);
            } else {
                // Base world or editor instance: hard delete
                repository.delete(directEntry.get());
                log.debug("Chest deleted: worldId={}, name={}", lookupWorldId, name);
            }
            return;
        }

        // For player instance worlds: check if chest exists in base world and create tombstone
        if (parsedWorldId.isInstance() && !parsedWorldId.isEditorInstance()) {
            var baseEntry = repository.findByWorldIdAndName(
                    parsedWorldId.toBaseWorldId().getId(), name);
            if (baseEntry.isPresent()) {
                WChest tombstone = WChest.builder()
                        .worldId(worldId)
                        .name(name)
                        .title(baseEntry.get().getTitle())
                        .type(baseEntry.get().getType())
                        .tombstone(true)
                        .build();
                tombstone.touchCreate();
                repository.save(tombstone);
                log.info("COW tombstone created for chest: worldId={}, name={}", worldId, name);
            }
        }
    }

    /**
     * Delete all chests for a world (used for instance cleanup).
     */
    @Transactional
    public void deleteByWorldId(String worldId) {
        repository.deleteByWorldId(worldId);
        log.info("Deleted all chests for worldId={}", worldId);
    }

    // ===== Bulk operations for world resource management (delete / duplicate) =====

    /**
     * Delete all chests belonging to the given worldId and return the number of deleted documents.
     * Used by world resource deletion. Operates directly on the chest collection (no COW resolution).
     *
     * @param worldId the world whose chests are removed
     * @return the number of deleted chest documents
     */
    @Transactional
    public long deleteAllByWorldId(String worldId) {
        var result = mongoTemplate.remove(new Query(Criteria.where("worldId").is(worldId)), WChest.class);
        log.info("Deleted {} chests for world {}", result.getDeletedCount(), worldId);
        return result.getDeletedCount();
    }

    /**
     * Return all distinct worldIds that currently have at least one chest document.
     * Used to enumerate worlds known to the chest subsystem.
     */
    @Transactional(readOnly = true)
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WChest.class, String.class);
    }

    /**
     * Duplicate all chests from a source world into a target world.
     * Creates independent copies (new documents with deep-copied item lists) in the target world.
     * Operates directly on the chest collection (no COW resolution) to mirror a raw world copy.
     *
     * @param sourceWorldId the world to copy chests from
     * @param targetWorldId the world to copy chests into
     * @return the number of duplicated chests
     */
    @Transactional
    public int duplicateToWorld(String sourceWorldId, String targetWorldId) {
        List<WChest> sourceChests = repository.findByWorldId(sourceWorldId);
        log.info("Found {} chests in source world {}", sourceChests.size(), sourceWorldId);

        int duplicatedCount = 0;
        for (WChest source : sourceChests) {
            WChest target = WChest.builder()
                    .worldId(targetWorldId)
                    .name(source.getName())
                    .title(source.getTitle())
                    .description(source.getDescription())
                    .playerId(source.getPlayerId())
                    .type(source.getType())
                    .pin(source.getPin())
                    .capacity(source.getCapacity())
                    .keyId(source.getKeyId())
                    .lockPickingDifficulty(source.getLockPickingDifficulty())
                    .items(copyItems(WorldId.unchecked(targetWorldId), source.getItems()))
                    .enabled(source.isEnabled())
                    .build();
            target.touchCreate();
            repository.save(target);
            duplicatedCount++;
        }

        log.info("Duplicated {} chests from world {} to {}", duplicatedCount, sourceWorldId, targetWorldId);
        return duplicatedCount;
    }

    /** Independent copies, a unique item can not be in two chests */
    private List<ItemRef> copyItems(WorldId worldId, List<ItemRef> items) {
        List<ItemRef> copies = new ArrayList<>();
        if (items == null) return copies;
        for (ItemRef item : items) {
            copies.add(ItemRef.builder()
                    .itemId(itemService.copy(worldId, item.getItemId()))
                    .name(item.getName())
                    .texture(item.getTexture())
                    .amount(item.getAmount())
                    .build());
        }
        return copies;
    }
}
