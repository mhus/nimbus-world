package de.mhus.nimbus.shared.schema;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Lease which allows one pod at a time to migrate. */
@Document(collection = "schema_migration_lock")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SchemaMigrationLockDocument {

    @Id
    private String id;

    private String owner;

    private Instant acquiredAt;

    private Instant expiresAt;
}
