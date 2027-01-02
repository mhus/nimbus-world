package de.mhus.nimbus.world.control.service.sync;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads and writes raw documents as YAML files and turns file content into documents for the database. */
@Component
public class SyncDocuments {

    /** Suffix of the files with a document. */
    public static final String SUFFIX = ".yaml";

    private static final String WORLD_ID = "worldId";
    /** All timestamps of the entities are top level fields with this ending. */
    private static final String TIMESTAMP_ENDING = "At";

    private final YAMLMapper yamlMapper;
    private final DocumentTransformer transformer;

    public SyncDocuments(@Qualifier("syncYamlMapper") YAMLMapper yamlMapper, DocumentTransformer transformer) {
        this.yamlMapper = yamlMapper;
        this.transformer = transformer;
    }

    /** Writes a document or another structure as YAML. */
    public void write(Path file, Object content) throws IOException {
        yamlMapper.writeValue(file, content);
    }

    /**
     * Reads a document.
     *
     * @throws IOException if the file does not contain one
     */
    public Document read(Path file) throws IOException {
        Document content = yamlMapper.readValue(file, Document.class);
        if (content == null) {
            throw new IOException("File is empty");
        }
        return toDocument(content);
    }

    /**
     * Makes sure that the key of a document is a string. Files of earlier releases contain names like 007
     * without quotes, they are read as a number. In this case the key is taken from the file name.
     */
    public void repairKey(Document doc, String keyField, String fileName) {
        Object key = doc.get(keyField);
        if (key != null && !(key instanceof String)) {
            doc.put(keyField, fileName);
        }
    }

    /** Prepares a document of a file for the database of the target world. */
    public Document toImport(Document doc, ExternalResourceDTO definition, String targetWorldId) {
        Document result = transformer.transformForImport(doc, definition);
        result.put(WORLD_ID, targetWorldId);
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getKey().endsWith(TIMESTAMP_ENDING) && entry.getValue() instanceof String text) {
                entry.setValue(Date.from(OffsetDateTime.parse(text).toInstant()));
            }
        }
        return result;
    }

    /** The world to import into. */
    public static String targetWorldId(WorldId worldId, ExternalResourceDTO definition) {
        return StringUtils.defaultIfBlank(definition.getWorldId(), worldId.getId());
    }

    /** Whether the stored document was changed after the one of the file. */
    public static boolean isNewer(Document stored, Document file) {
        Instant storedAt = changedAt(stored);
        Instant fileAt = changedAt(file);
        return storedAt != null && fileAt != null && storedAt.isAfter(fileAt);
    }

    private static Instant changedAt(Document doc) {
        return Stream.of(doc.get("updatedAt"), doc.get("createdAt"))
                .filter(Objects::nonNull)
                .filter(Date.class::isInstance)
                .map(date -> ((Date) date).toInstant())
                .max(Instant::compareTo)
                .orElse(null);
    }

    private static Document toDocument(Map<?, ?> map) {
        Document result = new Document();
        map.forEach((key, value) -> result.put(String.valueOf(key), toBsonValue(value)));
        return result;
    }

    private static Object toBsonValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return toDocument(map);
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>(list.size());
            list.forEach(item -> result.add(toBsonValue(item)));
            return result;
        }
        return value;
    }
}
