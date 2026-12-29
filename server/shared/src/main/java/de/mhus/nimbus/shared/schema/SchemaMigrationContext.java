package de.mhus.nimbus.shared.schema;

import org.springframework.data.mongodb.core.MongoTemplate;

/** Everything a {@link SchemaMigration} is allowed to use. */
public record SchemaMigrationContext(MongoTemplate mongoTemplate, String migrationId, String ownerId) {}
