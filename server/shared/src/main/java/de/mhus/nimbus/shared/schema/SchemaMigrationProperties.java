package de.mhus.nimbus.shared.schema;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings of the schema migration. */
@Data
@ConfigurationProperties(prefix = "nimbus.schema")
public class SchemaMigrationProperties {

    /** Run pending migrations while the application starts. */
    private boolean migrateOnBoot = true;

    /** Lifetime of the lease; must exceed the longest single migration. */
    private Duration lockTtl = Duration.ofMinutes(15);

    /** How long to wait for another pod to finish. */
    private Duration lockWait = Duration.ofMinutes(5);

    private Duration lockPollInterval = Duration.ofSeconds(2);
}
