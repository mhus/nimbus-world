package de.mhus.nimbus.shared.schema;

import java.util.List;

/** Result of one migration run. */
public record SchemaMigrationReport(
        List<String> applied, String version, boolean appliedByOtherPod, boolean baselined) {}
