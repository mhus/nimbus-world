package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.document.DocumentConflictException;
import de.mhus.nimbus.world.shared.document.DocumentPath;
import de.mhus.nimbus.world.shared.document.WDocumentSummary;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationExpression;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for managing WDocument entities.
 * Documents can exist in worlds or world collections, but not in world instances.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WDocumentService {

    private static final AggregationExpression CONTENT_LENGTH =
            context -> new Document("$strLenCP", new Document("$ifNull", List.of("$content", "")));

    private final WDocumentRepository repository;
    private final MongoTemplate mongoTemplate;

    /**
     * Find document by documentId.
     */
    @Transactional(readOnly = true)
    public Optional<WDocument> findByDocumentId(WorldId worldId, String collection, String documentId) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.findByWorldIdAndCollectionAndDocumentId(worldId.getId(), collection, documentId);
    }

    /**
     * Find document by documentId.
     */
    @Transactional(readOnly = true)
    public Optional<WDocument> findByDocumentId(WorldId worldId, String documentId) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.findByWorldIdAndDocumentId(worldId.getId(), documentId);
    }

    /**
     * Find document by technical name.
     */
    @Transactional(readOnly = true)
    public Optional<WDocument> findByName(WorldId worldId, String collection, String name) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.findFirstByWorldIdAndCollectionAndNameOrderByCreatedAtDesc(worldId.getId(), collection, name);
    }

    /**
     * Find all documents for specific worldId and collection.
     */
    @Transactional(readOnly = true)
    public List<WDocument> findByCollection(WorldId worldId, String collection) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.findByWorldIdAndCollection(worldId.getId(), collection);
    }

    /**
     * Find all documents for specific worldId.
     */
    @Transactional(readOnly = true)
    public List<WDocument> findByWorldId(WorldId worldId) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.findByWorldId(worldId.getId());
    }

    /**
     * Find all documents for specific worldId and type.
     */
    @Transactional(readOnly = true)
    public List<WDocument> findByType(WorldId worldId, String type) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.findByWorldIdAndType(worldId.getId(), type);
    }

    /**
     * Lookup documents from multiple sources:
     * - Search in the specified worldId and collection
     * - If worldId is not a collection, also search in the region collection
     * - Also search in '@shared:collection'
     * All results are merged and returned as one collection.
     *
     * @param worldId The world identifier
     * @param collection The collection name
     * @return List of all documents from all sources
     */
    @Transactional(readOnly = true)
    public List<WDocument> lookupDocuments(WorldId worldId, String collection) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        if (Strings.isBlank(collection)) {
            throw new IllegalArgumentException("collection required");
        }

        Set<String> uniqueIds = new HashSet<>();
        List<WDocument> results = new ArrayList<>();

        // 1. Search in the specified worldId
        List<WDocument> worldDocs = repository.findByWorldIdAndCollection(worldId.getId(), collection);
        for (WDocument doc : worldDocs) {
            String key = doc.getWorldId() + ":" + doc.getCollection() + ":" + doc.getDocumentId();
            if (uniqueIds.add(key)) {
                results.add(doc);
            }
        }
        log.debug("Found {} documents in worldId={}, collection={}", worldDocs.size(), worldId, collection);

        // 2. If worldId is not a collection, also search in the region collection
        if (!worldId.isCollection()) {
            WorldId regionCollection = worldId.toRegionCollection();
            List<WDocument> regionDocs = repository.findByWorldIdAndCollection(regionCollection.getId(), collection);
            for (WDocument doc : regionDocs) {
                String key = doc.getWorldId() + ":" + doc.getCollection() + ":" + doc.getDocumentId();
                if (uniqueIds.add(key)) {
                    results.add(doc);
                }
            }
            log.debug(
                    "Found {} documents in region collection={}, collection={}",
                    regionDocs.size(),
                    regionCollection,
                    collection);
        }

        // 3. Search in '@shared:collection'
        WorldId sharedCollection = WorldId.of(WorldId.COLLECTION_SHARED, collection)
                .orElseThrow(() -> new IllegalArgumentException("Invalid shared collection: " + collection));
        List<WDocument> sharedDocs = repository.findByWorldIdAndCollection(sharedCollection.getId(), collection);
        for (WDocument doc : sharedDocs) {
            String key = doc.getWorldId() + ":" + doc.getCollection() + ":" + doc.getDocumentId();
            if (uniqueIds.add(key)) {
                results.add(doc);
            }
        }
        log.debug(
                "Found {} documents in shared collection={}, collection={}",
                sharedDocs.size(),
                sharedCollection,
                collection);

        log.debug("Total documents found: {} (from {} unique sources)", results.size(), uniqueIds.size());
        return results;
    }

    /**
     * Save or update a document.
     */
    @Transactional
    public WDocument save(WorldId worldId, String collection, String documentId, Consumer<WDocument> updater) {
        if (worldId == null) {
            throw new IllegalArgumentException("worldId required");
        }
        if (Strings.isBlank(collection)) {
            throw new IllegalArgumentException("collection required");
        }
        if (Strings.isBlank(documentId)) {
            throw new IllegalArgumentException("documentId required");
        }
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }

        WDocument document = repository
                .findByWorldIdAndCollectionAndDocumentId(worldId.getId(), collection, documentId)
                .orElseGet(() -> {
                    WDocument neu = WDocument.builder()
                            .worldId(worldId.getId())
                            .collection(collection)
                            .documentId(documentId)
                            .build();
                    neu.touchCreate();
                    log.debug(
                            "Creating new WDocument: worldId={}, collection={}, documentId={}",
                            worldId,
                            collection,
                            documentId);
                    return neu;
                });

        // Apply the updater first to get the name
        updater.accept(document);

        // Check for duplicate names - if found, update the existing document instead of creating a duplicate
        if (!Strings.isBlank(document.getName())) {
            Optional<WDocument> existingByName = repository.findFirstByWorldIdAndCollectionAndNameOrderByCreatedAtDesc(
                    worldId.getId(), collection, document.getName());

            if (existingByName.isPresent()
                    && !existingByName.get().getDocumentId().equals(documentId)) {
                log.info(
                        "Document with name '{}' already exists in worldId={}, collection={} (documentId={}). "
                                + "Updating existing document instead of creating duplicate.",
                        document.getName(),
                        worldId,
                        collection,
                        existingByName.get().getDocumentId());

                // Use the existing document and apply the updater to it
                document = existingByName.get();
                updater.accept(document);
            }
        }

        document.touchUpdate();

        WDocument saved = repository.save(document);
        log.debug("Saved WDocument: worldId={}, collection={}, documentId={}", worldId, collection, documentId);
        return saved;
    }

    /**
     * Save all documents.
     */
    @Transactional
    public List<WDocument> saveAll(List<WDocument> documents) {
        List<WDocument> toSave = new ArrayList<>();

        // Check for duplicate names and merge with existing documents if found
        for (WDocument doc : documents) {
            WDocument documentToSave = doc;

            if (!Strings.isBlank(doc.getName())) {
                Optional<WDocument> existingByName =
                        repository.findFirstByWorldIdAndCollectionAndNameOrderByCreatedAtDesc(
                                doc.getWorldId(), doc.getCollection(), doc.getName());

                if (existingByName.isPresent()
                        && !existingByName.get().getDocumentId().equals(doc.getDocumentId())) {
                    log.info(
                            "Document with name '{}' already exists in worldId={}, collection={} (documentId={}). "
                                    + "Updating existing document instead of creating duplicate.",
                            doc.getName(),
                            doc.getWorldId(),
                            doc.getCollection(),
                            existingByName.get().getDocumentId());

                    // Use the existing document and copy data from the new one
                    documentToSave = existingByName.get();
                    // Copy fields from new document to existing one
                    documentToSave.setTitle(doc.getTitle());
                    documentToSave.setLanguage(doc.getLanguage());
                    documentToSave.setFormat(doc.getFormat());
                    documentToSave.setContent(doc.getContent());
                    documentToSave.setType(doc.getType());
                    documentToSave.setMetadata(doc.getMetadata());
                }
            }

            if (documentToSave.getCreatedAt() == null) {
                documentToSave.touchCreate();
            }
            documentToSave.touchUpdate();
            toSave.add(documentToSave);
        }

        List<WDocument> saved = repository.saveAll(toSave);
        log.debug("Saved {} WDocument entities", saved.size());
        return saved;
    }

    /**
     * Update a document.
     */
    @Transactional
    public Optional<WDocument> update(
            WorldId worldId, String collection, String documentId, Consumer<WDocument> updater) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }

        return repository
                .findByWorldIdAndCollectionAndDocumentId(worldId.getId(), collection, documentId)
                .map(document -> {
                    updater.accept(document);
                    document.touchUpdate();
                    WDocument saved = repository.save(document);
                    log.debug(
                            "Updated WDocument: worldId={}, collection={}, documentId={}",
                            worldId,
                            collection,
                            documentId);
                    return saved;
                });
    }

    /**
     * Delete a document.
     */
    @Transactional
    public boolean delete(WorldId worldId, String collection, String documentId) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }

        return repository
                .findByWorldIdAndCollectionAndDocumentId(worldId.getId(), collection, documentId)
                .map(document -> {
                    repository.delete(document);
                    log.debug(
                            "Deleted WDocument: worldId={}, collection={}, documentId={}",
                            worldId,
                            collection,
                            documentId);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Check if a document exists.
     */
    @Transactional(readOnly = true)
    public boolean exists(WorldId worldId, String collection, String documentId) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
        return repository.existsByWorldIdAndCollectionAndDocumentId(worldId.getId(), collection, documentId);
    }

    // ========== Metadata Methods (without content) ==========

    /**
     * Find all documents metadata for specific worldId and collection (without content).
     */
    @Transactional(readOnly = true)
    public List<WDocumentMetadata> findMetadataByCollection(WorldId worldId, String collection) {
        return findByCollection(worldId, collection).stream()
                .map(WDocumentMetadata::fromDocument)
                .collect(Collectors.toList());
    }

    /**
     * Find all documents metadata for specific worldId (without content).
     */
    @Transactional(readOnly = true)
    public List<WDocumentMetadata> findMetadataByWorldId(WorldId worldId) {
        return findByWorldId(worldId).stream()
                .map(WDocumentMetadata::fromDocument)
                .collect(Collectors.toList());
    }

    /**
     * Find all documents metadata for specific worldId and type (without content).
     */
    @Transactional(readOnly = true)
    public List<WDocumentMetadata> findMetadataByType(WorldId worldId, String type) {
        return findByType(worldId, type).stream()
                .map(WDocumentMetadata::fromDocument)
                .collect(Collectors.toList());
    }

    /**
     * Lookup documents metadata from multiple sources (without content).
     * Same as lookupDocuments() but returns only metadata without the large content field.
     */
    @Transactional(readOnly = true)
    public List<WDocumentMetadata> lookupDocumentsMetadata(WorldId worldId, String collection) {
        return lookupDocuments(worldId, collection).stream()
                .map(WDocumentMetadata::fromDocument)
                .collect(Collectors.toList());
    }

    // ========== Path addressing and partial updates ==========

    /**
     * Find a document by its path {@code collection/name}. The documentId is
     * accepted in place of the name, because the name is optional.
     */
    @Transactional(readOnly = true)
    public Optional<WDocument> findByPath(WorldId worldId, DocumentPath path) {
        return findByName(worldId, path.collection(), path.name())
                .or(() -> findByDocumentId(worldId, path.collection(), path.name()));
    }

    /**
     * Number of documents per collection, sorted by collection name.
     */
    @Transactional(readOnly = true)
    public Map<String, Long> countByCollection(WorldId worldId) {
        requireNoPlayerInstance(worldId);
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("worldId").is(worldId.getId())),
                Aggregation.group("collection").count().as("count"),
                Aggregation.sort(Sort.Direction.ASC, "_id"));
        Map<String, Long> result = new LinkedHashMap<>();
        for (Document row : mongoTemplate
                .aggregate(aggregation, WDocument.class, Document.class)
                .getMappedResults()) {
            result.put(row.getString("_id"), ((Number) row.get("count")).longValue());
        }
        return result;
    }

    /**
     * List documents sorted by collection and name, the newest first if a name is
     * used more than once. The content stays in the database, only its length is
     * returned.
     *
     * @param collection collection name or null for all collections
     * @param namePrefix prefix of the document name or null
     * @param limit      maximum number of rows
     */
    @Transactional(readOnly = true)
    public List<WDocumentSummary> findSummaries(WorldId worldId, String collection, String namePrefix, int limit) {
        requireNoPlayerInstance(worldId);
        Criteria criteria = Criteria.where("worldId").is(worldId.getId());
        if (!Strings.isBlank(collection)) {
            criteria.and("collection").is(collection);
        }
        if (!Strings.isBlank(namePrefix)) {
            criteria.and("name").regex("^" + Pattern.quote(namePrefix));
        }
        // Project before sorting, so the sort does not have to hold the contents in memory.
        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(criteria),
                Aggregation.project(
                                "documentId",
                                "collection",
                                "name",
                                "title",
                                "type",
                                "format",
                                "language",
                                "summary",
                                "readOnly",
                                "createdAt",
                                "updatedAt")
                        .and(CONTENT_LENGTH)
                        .as("contentLength"),
                Aggregation.sort(Sort.by("collection", "name")
                        .and(Sort.by(Sort.Direction.DESC, "createdAt"))
                        .and(Sort.by("documentId"))),
                Aggregation.limit(limit));
        return mongoTemplate
                .aggregate(aggregation, WDocument.class, WDocumentSummary.class)
                .getMappedResults();
    }

    /**
     * Create a document at a path that is not in use yet.
     */
    @Transactional
    public WDocument create(WorldId worldId, DocumentPath path, Consumer<WDocument> initializer) {
        if (findByPath(worldId, path).isPresent()) {
            throw new DocumentConflictException("Document '" + path + "' already exists");
        }
        WDocument document = WDocument.builder()
                .worldId(worldId.getId())
                .collection(path.collection())
                .documentId(UUID.randomUUID().toString())
                .name(path.name())
                .build();
        initializer.accept(document);
        document.touchCreate();
        WDocument saved = repository.save(document);
        log.debug("Created WDocument: worldId={}, path={}", worldId, path);
        return saved;
    }

    /**
     * Write the editable fields of a loaded document back, but only if nobody
     * changed the document since it was loaded.
     *
     * @throws IllegalStateException     if the document is read-only
     * @throws DocumentConflictException if the document changed or was deleted meanwhile
     */
    @Transactional
    public void updateIfUnchanged(WDocument document) {
        if (document.isReadOnly()) {
            throw new IllegalStateException(
                    "Document '" + document.getCollection() + "/" + document.getName() + "' is read-only");
        }
        Instant loadedAt = document.getUpdatedAt();
        // MongoDB stores milliseconds; the new timestamp must differ from the loaded one.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        if (loadedAt != null && !now.isAfter(loadedAt)) {
            now = loadedAt.plusMillis(1);
        }
        Query unchanged = new Query(
                Criteria.where("_id").is(document.getId()).and("updatedAt").is(loadedAt));
        Update update = new Update()
                .set("content", document.getContent())
                .set("title", document.getTitle())
                .set("type", document.getType())
                .set("format", document.getFormat())
                .set("language", document.getLanguage())
                .set("summary", document.getSummary())
                .set("updatedAt", now);
        if (mongoTemplate.updateFirst(unchanged, update, WDocument.class).getMatchedCount() == 0) {
            throw new DocumentConflictException("Document '" + document.getCollection() + "/" + document.getName()
                    + "' was changed by someone else, read it again");
        }
        document.setUpdatedAt(now);
        log.debug("Updated WDocument: worldId={}, documentId={}", document.getWorldId(), document.getDocumentId());
    }

    private static void requireNoPlayerInstance(WorldId worldId) {
        if (worldId.isInstance() && !worldId.isEditorInstance()) {
            throw new IllegalArgumentException("worldId must not be a player instance id");
        }
    }

    // ========== Bulk World Operations (data ownership) ==========

    /**
     * Delete ALL documents of a world (identified by its raw worldId string,
     * which may also be a collection id). Owner-level bulk operation so callers
     * do not query the WDocument collection directly (data ownership).
     *
     * @return number of deleted documents
     */
    @Transactional
    public int deleteAllByWorldId(String worldId) {
        var result = mongoTemplate.remove(new Query(Criteria.where("worldId").is(worldId)), WDocument.class);
        log.info("Deleted {} documents for world {}", result.getDeletedCount(), worldId);
        return (int) result.getDeletedCount();
    }

    /**
     * Distinct world IDs that have documents (owner-level; avoids callers
     * querying the WDocument collection directly).
     */
    public List<String> findDistinctWorldIds() {
        return mongoTemplate.findDistinct(new Query(), "worldId", WDocument.class, String.class);
    }

    /**
     * Duplicate ALL documents from a source world to a target world. Copies each
     * document as a new entity (fresh create timestamps) preserving all business
     * fields. Owner-level bulk operation so callers do not touch the WDocument
     * repository directly (data ownership).
     *
     * @return number of duplicated documents
     */
    @Transactional
    public int duplicateToWorld(String sourceWorldId, String targetWorldId) {
        List<WDocument> sourceDocuments = repository.findByWorldId(sourceWorldId);
        log.info("Found {} documents in source world {}", sourceDocuments.size(), sourceWorldId);

        List<WDocument> targets = new ArrayList<>();
        for (WDocument source : sourceDocuments) {
            WDocument target = WDocument.builder()
                    .worldId(targetWorldId)
                    .collection(source.getCollection())
                    .documentId(source.getDocumentId())
                    .name(source.getName())
                    .title(source.getTitle())
                    .language(source.getLanguage())
                    .format(source.getFormat())
                    .content(source.getContent())
                    .summary(source.getSummary())
                    .metadata(source.getMetadata() != null ? new HashMap<>(source.getMetadata()) : null)
                    .parentDocumentId(source.getParentDocumentId())
                    .isMain(source.isMain())
                    .readOnly(source.isReadOnly())
                    .hash(source.getHash())
                    .type(source.getType())
                    .childType(source.getChildType())
                    .build();
            target.touchCreate();
            targets.add(target);
        }

        repository.saveAll(targets);
        log.info("Duplicated {} documents from world {} to {}", targets.size(), sourceWorldId, targetWorldId);
        return targets.size();
    }

    /**
     * Repair duplicate WDocument entries (unique: worldId + documentId).
     * Owner-level operation so callers do not access the WDocument collection
     * directly (data ownership). Matches the raw worldId exactly.
     *
     * @param worldId World identifier (raw stored worldId)
     * @return neutral repair result with duplicate counts
     */
    public DuplicateRepairResult repairDuplicates(String worldId) {
        return DuplicateRepairHelper.repairDuplicates(mongoTemplate, WDocument.class, "document", worldId, doc -> {
            String documentId = doc.getString("documentId");
            return documentId != null ? doc.getString("worldId") + "|" + documentId : null;
        });
    }

    // ==================== SYNC DOCUMENT FACADE ====================
    // Raw org.bson.Document access for the SYNC cluster (world-control). Keeps
    // data ownership with this service while preserving the raw-document
    // behavior sync requires: _class fields stay untouched and schema
    // migration is applied externally on the raw JSON. worldId is matched
    // exactly as stored.

    /**
     * Export all WDocument documents of a world as raw MongoDB Documents.
     */
    @Transactional(readOnly = true)
    public List<Document> exportDocuments(String worldId) {
        String collectionName = mongoTemplate.getCollectionName(WDocument.class);
        return mongoTemplate.find(new Query(Criteria.where("worldId").is(worldId)), Document.class, collectionName);
    }

    /**
     * Find a single WDocument document by worldId + documentId (unique key).
     */
    @Transactional(readOnly = true)
    public Optional<Document> findDocumentByWorldIdAndDocumentId(String worldId, String documentId) {
        String collectionName = mongoTemplate.getCollectionName(WDocument.class);
        Query query = new Query(
                Criteria.where("worldId").is(worldId).and("documentId").is(documentId));
        return Optional.ofNullable(mongoTemplate.findOne(query, Document.class, collectionName));
    }

    /**
     * Upsert a raw WDocument document, reconciling the {@code _id} by the unique
     * key (worldId + documentId): reuse the existing document's {@code _id} when
     * present, otherwise let MongoDB assign a new one.
     */
    @Transactional
    public Document upsertDocument(Document doc) {
        String collectionName = mongoTemplate.getCollectionName(WDocument.class);
        Query query = new Query(Criteria.where("worldId")
                .is(doc.getString("worldId"))
                .and("documentId")
                .is(doc.getString("documentId")));
        Document existing = mongoTemplate.findOne(query, Document.class, collectionName);
        doc.remove("_id");
        if (existing != null) {
            doc.put("_id", existing.get("_id"));
        }
        return mongoTemplate.save(doc, collectionName);
    }

    /**
     * Delete a WDocument document by its raw MongoDB {@code _id}.
     */
    @Transactional
    public void deleteDocumentById(Object id) {
        String collectionName = mongoTemplate.getCollectionName(WDocument.class);
        mongoTemplate.remove(new Query(Criteria.where("_id").is(id)), collectionName);
    }
}
