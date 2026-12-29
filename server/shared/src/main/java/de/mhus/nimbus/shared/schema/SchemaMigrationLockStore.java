package de.mhus.nimbus.shared.schema;

import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/** Atomic operations on the migration lease. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SchemaMigrationLockStore {

    static final String LOCK_ID = "global";

    private static final String F_ID = "_id";
    private static final String F_OWNER = "owner";
    private static final String F_ACQUIRED_AT = "acquiredAt";
    private static final String F_EXPIRES_AT = "expiresAt";

    private final MongoTemplate mongoTemplate;

    /** Takes the lock if it is free or expired. */
    public boolean tryAcquire(String owner, Instant now, Instant expiresAt) {
        if (!mongoTemplate.exists(Query.query(Criteria.where(F_ID).is(LOCK_ID)), SchemaMigrationLockDocument.class)) {
            try {
                mongoTemplate.insert(SchemaMigrationLockDocument.builder()
                        .id(LOCK_ID)
                        .owner(owner)
                        .acquiredAt(now)
                        .expiresAt(expiresAt)
                        .build());
                return true;
            } catch (DuplicateKeyException e) {
                log.debug("Schema migration lock was inserted concurrently");
            }
        }
        Criteria free = Criteria.where(F_OWNER).is(null);
        Criteria expired = Criteria.where(F_EXPIRES_AT).lte(now);
        Query query = new Query(
                new Criteria().andOperator(Criteria.where(F_ID).is(LOCK_ID), new Criteria().orOperator(free, expired)));
        Update update = new Update().set(F_OWNER, owner).set(F_ACQUIRED_AT, now).set(F_EXPIRES_AT, expiresAt);
        return modify(query, update);
    }

    /** Extends the lease. False means the lock has been taken over. */
    public boolean renew(String owner, Instant expiresAt) {
        return modify(ownedBy(owner), new Update().set(F_EXPIRES_AT, expiresAt));
    }

    /** Releases the lock if the owner still holds it. */
    public boolean release(String owner) {
        return modify(
                ownedBy(owner),
                new Update().set(F_OWNER, null).set(F_ACQUIRED_AT, null).set(F_EXPIRES_AT, null));
    }

    private Query ownedBy(String owner) {
        return Query.query(Criteria.where(F_ID).is(LOCK_ID).and(F_OWNER).is(owner));
    }

    private boolean modify(Query query, Update update) {
        return mongoTemplate.findAndModify(
                        query,
                        update,
                        FindAndModifyOptions.options().returnNew(true),
                        SchemaMigrationLockDocument.class)
                != null;
    }
}
