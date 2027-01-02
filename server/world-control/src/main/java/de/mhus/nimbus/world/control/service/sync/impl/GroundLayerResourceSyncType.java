package de.mhus.nimbus.world.control.service.sync.impl;

import de.mhus.nimbus.world.control.service.sync.SyncDirectory;
import de.mhus.nimbus.world.control.service.sync.SyncDocuments;
import de.mhus.nimbus.world.control.service.sync.SyncTally;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.layer.LayerChunkData;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.layer.WLayerTerrain;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Import/export of GROUND layers with their terrain chunks as JSON files. */
@Service
public class GroundLayerResourceSyncType extends LayerSyncType {

    static final String DIRECTORY = "ground";

    private static final String CHUNK_SUFFIX = ".json";
    private static final Pattern CHUNK_KEY = Pattern.compile("(-?\\d+):(-?\\d+)");
    /** Chunks per axis in one subdirectory. */
    private static final int CHUNKS_PER_DIRECTORY = 100;

    private final ObjectMapper objectMapper;

    public GroundLayerResourceSyncType(WLayerService layerService, SyncDocuments documents, ObjectMapper objectMapper) {
        super("ground", DIRECTORY, LayerType.GROUND, layerService, documents);
        this.objectMapper = objectMapper;
    }

    @Override
    void exportContent(String worldId, String layerDataId, SyncDirectory directory, SyncTally tally) {
        exportSchemaInfo(worldId, layerDataId, directory, tally);
        for (WLayerTerrain terrain : layerService.findTerrainsByWorldIdAndLayerDataId(worldId, layerDataId)) {
            try {
                if (terrain.getStorageId() == null) {
                    throw new IOException("Chunk without storage");
                }
                Files.writeString(
                        directory.claim(fileNames(terrain.getChunkKey()), CHUNK_SUFFIX),
                        formatJsonForGit(layerService.loadTerrainChunkRawJson(terrain)));
                tally.written();
            } catch (Exception e) {
                tally.failed(
                        "chunk " + terrain.getChunkKey() + " of "
                                + directory.root().getFileName(),
                        e);
            }
        }
    }

    private static List<String> fileNames(String chunkKey) {
        Matcher matcher = CHUNK_KEY.matcher(chunkKey);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid chunk key " + chunkKey);
        }
        int cx = Integer.parseInt(matcher.group(1));
        int cz = Integer.parseInt(matcher.group(2));
        return List.of(cx / CHUNKS_PER_DIRECTORY + "_" + cz / CHUNKS_PER_DIRECTORY, "chunk_" + cx + "_" + cz);
    }

    /** Writes the schema of the stored chunks as information for the reader of the files. */
    private void exportSchemaInfo(String worldId, String layerDataId, SyncDirectory directory, SyncTally tally) {
        try {
            var schema = layerService.readFirstTerrainChunkSchema(worldId, layerDataId);
            if (schema.isPresent()) {
                documents.write(
                        directory.claim(List.of("_schema"), SyncDocuments.SUFFIX),
                        Map.of(
                                "schema", String.valueOf(schema.get().schema()),
                                "schemaVersion", String.valueOf(schema.get().schemaVersion())));
            }
        } catch (Exception e) {
            tally.failed("schema of " + directory.root().getFileName(), e);
        }
    }

    @Override
    List<Path> contentFiles(SyncDirectory directory) throws IOException {
        return directory.files(CHUNK_SUFFIX);
    }

    @Override
    ImportedContent importContent(ImportedLayer layer, ExternalResourceDTO definition, boolean force, SyncTally tally)
            throws IOException {
        Set<String> chunkKeys = new HashSet<>();
        for (Path file : layer.directory().files(CHUNK_SUFFIX)) {
            try {
                String json = Files.readString(file);
                var coordinates = objectMapper.readTree(json);
                if (!coordinates.path("cx").isIntegralNumber()
                        || !coordinates.path("cz").isIntegralNumber()) {
                    throw new IOException("Chunk without cx and cz");
                }
                String chunkKey = coordinates.path("cx").intValue() + ":"
                        + coordinates.path("cz").intValue();
                if (!chunkKeys.add(chunkKey)) {
                    throw new IOException("There is another file for chunk " + chunkKey);
                }
                layerService.saveTerrainChunk(
                        layer.worldId(),
                        layer.layerDataId(),
                        chunkKey,
                        objectMapper.treeToValue(coordinates, LayerChunkData.class));
                tally.written();
            } catch (Exception e) {
                tally.failed(layer.directory().root().getParent().relativize(file), e);
            }
        }
        return new ImportedChunks(layer, chunkKeys);
    }

    private final class ImportedChunks implements ImportedContent {

        private final ImportedLayer layer;
        private final Set<String> chunkKeys;

        private ImportedChunks(ImportedLayer layer, Set<String> chunkKeys) {
            this.layer = layer;
            this.chunkKeys = chunkKeys;
        }

        @Override
        public void removeOthers(SyncTally tally) {
            for (String chunkKey : layerService.findTerrainChunkKeys(layer.worldId(), layer.layerDataId())) {
                if (!chunkKeys.contains(chunkKey)) {
                    layerService.deleteTerrainChunk(layer.worldId(), layer.layerDataId(), chunkKey);
                    tally.deleted("chunk " + chunkKey + " of "
                            + layer.directory().root().getFileName());
                }
            }
        }

        @Override
        public void finish(SyncTally tally) {
            // The chunks are marked as dirty one by one
        }
    }

    /**
     * Format JSON for better git diff: a new line after each bracket and comma outside of texts, no indentation.
     */
    private static String formatJsonForGit(String json) {
        StringBuilder formatted = new StringBuilder(json.length() * 2);
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            formatted.append(c);
            if (escaped) {
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                inString = !inString;
            } else if (!inString && "{}[],".indexOf(c) >= 0) {
                formatted.append('\n');
            }
        }
        return formatted.toString();
    }
}
