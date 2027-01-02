package de.mhus.nimbus.world.control.service.sync;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Interface for type-specific import/export implementations.
 * Each implementation handles one type of resource (asset, backdrop, blocktype, model, ground, ...).
 * A single file or document that fails does not stop the others, it is reported in the result.
 */
public interface ResourceSyncType {

    /** Type identifier, e.g. "asset" or "ground". */
    String name();

    /**
     * Export data to filesystem.
     *
     * @param dataPath       Root export path
     * @param worldId        World to export from
     * @param force          Force export even if updatedAt hasn't changed
     * @param removeOvertaken Remove files that no longer exist in database, nothing is removed if a document failed
     * @return Export result
     * @throws IOException if file operations fail
     */
    ExportResult export(Path dataPath, WorldId worldId, boolean force, boolean removeOvertaken) throws IOException;

    /**
     * Result of export operation for a single type.
     *
     * @param failures descriptions of the documents which are not exported
     */
    record ExportResult(int exported, int deleted, List<String> failures) {}

    /**
     * Import data from filesystem.
     *
     * @param dataPath       Root import path
     * @param worldId        World to import into if the definition has none
     * @param definition     ExternalResourceDTO with prefixMapping and target worldId
     * @param force          Force import even if DB is newer
     * @param removeOvertaken Remove entities that no longer exist in filesystem, nothing is removed if a file failed
     *                       or if there are no files at all
     * @return Import result
     * @throws IOException if file operations fail
     */
    ImportResult importData(
            Path dataPath, WorldId worldId, ExternalResourceDTO definition, boolean force, boolean removeOvertaken)
            throws IOException;

    /**
     * Result of import operation for a single type.
     *
     * @param failures descriptions of the files which are not imported
     */
    record ImportResult(int imported, int deleted, List<String> failures) {}
}
