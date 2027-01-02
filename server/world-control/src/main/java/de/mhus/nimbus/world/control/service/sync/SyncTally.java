package de.mhus.nimbus.world.control.service.sync;

import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/** Counts what happens in one run of a {@link ResourceSyncType}. */
@Slf4j
public class SyncTally {

    private final List<String> failures = new ArrayList<>();
    private int written;
    private int deleted;

    /** A document or file was transferred. */
    public void written() {
        written++;
    }

    /** A file or document without counterpart was removed. */
    public void deleted(Object what) {
        log.info("Deleted without counterpart: {}", what);
        deleted++;
    }

    /** A document or file could not be transferred. */
    public void failed(Object what, Exception cause) {
        log.warn("Failed to sync: {}", what, cause);
        failures.add(what + ": " + cause.getMessage());
    }

    public boolean hasFailures() {
        return !failures.isEmpty();
    }

    public ResourceSyncType.ExportResult toExportResult() {
        return new ResourceSyncType.ExportResult(written, deleted, List.copyOf(failures));
    }

    public ResourceSyncType.ImportResult toImportResult() {
        return new ResourceSyncType.ImportResult(written, deleted, List.copyOf(failures));
    }
}
