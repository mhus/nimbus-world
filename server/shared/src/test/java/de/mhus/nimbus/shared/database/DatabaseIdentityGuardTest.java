package de.mhus.nimbus.shared.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

class DatabaseIdentityGuardTest {

    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);

    private final DatabaseOwner world = new DatabaseOwner() {
        @Override
        public String owner() {
            return "world";
        }

        @Override
        public Set<String> foreignCollections() {
            return Set.of("uWorlds");
        }
    };

    private DatabaseIdentityGuard guard() {
        return new DatabaseIdentityGuard(mongoTemplate, List.of(world));
    }

    @Test
    void unclaimedDatabaseIsClaimed() {
        when(mongoTemplate.getCollectionNames()).thenReturn(Set.of("w_chunks"));

        guard().verify();

        ArgumentCaptor<DatabaseIdentityDocument> captor = ArgumentCaptor.forClass(DatabaseIdentityDocument.class);
        verify(mongoTemplate).insert(captor.capture());
        assertThat(captor.getValue().getOwner()).isEqualTo("world");
    }

    @Test
    void foreignIdentityIsRefused() {
        when(mongoTemplate.findById(DatabaseIdentityDocument.SINGLETON_ID, DatabaseIdentityDocument.class))
                .thenReturn(DatabaseIdentityDocument.builder().owner("universe").build());

        assertThatThrownBy(guard()::verify).isInstanceOf(DatabaseIdentityException.class);
    }

    @Test
    void unclaimedDatabaseWithForeignCollectionsIsNotClaimed() {
        when(mongoTemplate.getCollectionNames()).thenReturn(Set.of("uWorlds"));

        assertThatThrownBy(guard()::verify).isInstanceOf(DatabaseIdentityException.class);

        verify(mongoTemplate, never()).insert(any(DatabaseIdentityDocument.class));
    }

    @Test
    void exactlyOneOwnerIsRequired() {
        assertThatThrownBy(() -> new DatabaseIdentityGuard(mongoTemplate, List.of()))
                .isInstanceOf(DatabaseIdentityException.class);
        assertThatThrownBy(() -> new DatabaseIdentityGuard(mongoTemplate, List.of(world, world)))
                .isInstanceOf(DatabaseIdentityException.class);
    }
}
