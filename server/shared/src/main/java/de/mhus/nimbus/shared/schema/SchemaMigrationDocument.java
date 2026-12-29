package de.mhus.nimbus.shared.schema;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Marker of one migration; the id is the migration id. */
@Document(collection = "schema_migrations")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SchemaMigrationDocument {

    @Id
    private String id;

    private SchemaMigrationState status;

    private String migrationClass;

    private Instant appliedAt;

    private String appliedByPod;

    private long durationMs;

    private String error;
}
