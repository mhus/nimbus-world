package de.mhus.nimbus.world.control.service.sync;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Describes the content of a sync directory. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SyncManifest {

    /** Database schema version the files were exported from. */
    private String schemaVersion;
}
