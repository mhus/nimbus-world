package de.mhus.nimbus.shared.database;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

/** Refuses to start against a database of another application. */
@Service(DatabaseIdentityGuard.BEAN_NAME)
@Slf4j
public class DatabaseIdentityGuard {

    public static final String BEAN_NAME = "databaseIdentityGuard";

    private final MongoTemplate mongoTemplate;
    private final DatabaseOwner owner;

    public DatabaseIdentityGuard(MongoTemplate mongoTemplate, List<DatabaseOwner> owners) {
        this.mongoTemplate = mongoTemplate;
        if (owners.size() != 1) {
            throw new DatabaseIdentityException("Exactly one DatabaseOwner is required, found: "
                    + owners.stream().map(DatabaseOwner::owner).toList());
        }
        this.owner = owners.get(0);
    }

    @PostConstruct
    void verify() {
        DatabaseIdentityDocument found =
                mongoTemplate.findById(DatabaseIdentityDocument.SINGLETON_ID, DatabaseIdentityDocument.class);
        if (found == null) {
            claim();
        } else if (!owner.owner().equals(found.getOwner())) {
            throw new DatabaseIdentityException("Database belongs to '" + found.getOwner() + "', this process is '"
                    + owner.owner() + "'. Check the connection string.");
        }
    }

    private void claim() {
        Set<String> present = mongoTemplate.getCollectionNames();
        List<String> foreign = owner.foreignCollections().stream()
                .filter(present::contains)
                .sorted()
                .toList();
        if (!foreign.isEmpty()) {
            throw new DatabaseIdentityException("Refusing to claim the database for '" + owner.owner()
                    + "', it holds collections of another application: " + foreign);
        }
        try {
            mongoTemplate.insert(DatabaseIdentityDocument.builder()
                    .id(DatabaseIdentityDocument.SINGLETON_ID)
                    .owner(owner.owner())
                    .claimedAt(Instant.now())
                    .build());
            log.info("Database claimed for '{}'", owner.owner());
        } catch (DuplicateKeyException e) {
            verify();
        }
    }
}
