package de.mhus.nimbus.shared.database;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** The single document naming the owner of a database. */
@Document(collection = "database_identity")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DatabaseIdentityDocument {

    public static final String SINGLETON_ID = "identity";

    @Id
    private String id;

    private String owner;

    private Instant claimedAt;
}
