package de.mhus.nimbus.world.control.service.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.config.YamlMapperConfig;
import de.mhus.nimbus.world.control.service.sync.impl.AnythingResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.impl.BlockTypeResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.impl.DocumentResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.impl.HexGridResourceSyncType;
import de.mhus.nimbus.world.control.service.sync.impl.ItemPositionResourceSyncType;
import de.mhus.nimbus.world.shared.dto.ExternalResourceDTO;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WDocumentService;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WItemPositionService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentSyncTypeTest {

    private static final WorldId WORLD = WorldId.of("test:source").orElseThrow();
    private static final Date CHANGED = Date.from(Instant.parse("2026-05-04T10:00:00.120Z"));

    @TempDir
    Path dataPath;

    private final SyncDocuments documents =
            new SyncDocuments(new YamlMapperConfig().syncYamlMapper(), new DocumentTransformer());
    private final ExternalResourceDTO definition =
            ExternalResourceDTO.builder().worldId("test:source").build();

    private final InMemoryDocumentStore blocks = new InMemoryDocumentStore("worldId", "name");
    private final ResourceSyncType blockType =
            new BlockTypeResourceSyncType(mock(WBlockTypeService.class, delegatesTo(blocks)), documents);

    @Test
    void documentsAreTheSameAfterExportAndImport() throws Exception {
        add(blocks, block("007").append("value", 1.5).append("count", 7).append("version", "1.10"));
        add(blocks, block("0").append("list", List.of("1", "a: b", " x")).append("empty", null));
        add(blocks, block("a:b/c").append("text", "line 1\n  line 2\n\n").append("flag", "true"));
        List<Document> before = List.copyOf(blocks.documents);
        assertThat(blockType.export(dataPath, WORLD, true, true).failures()).isEmpty();
        blocks.documents.clear();

        var result = blockType.importData(dataPath, WORLD, definition, true, true);

        assertThat(result.failures()).isEmpty();
        assertThat(result.imported()).isEqualTo(3);
        assertThat(blocks.documents.stream().map(this::withoutId))
                .containsExactlyInAnyOrderElementsOf(
                        before.stream().map(this::withoutId).toList());
    }

    @Test
    void importGoesToTheWorldOfTheDefinitionAndRemovesOnlyThere() throws Exception {
        add(blocks, block("stone"));
        blockType.export(dataPath, WORLD, true, true);
        add(blocks, block("only in source"));
        add(blocks, block("only in target").append("worldId", "test:target"));
        definition.setWorldId("test:target");

        var result = blockType.importData(dataPath, WORLD, definition, true, true);

        assertThat(result.deleted()).isEqualTo(1);
        assertThat(blocks.documents.stream().map(doc -> doc.get("worldId") + " " + doc.get("name")))
                .containsExactlyInAnyOrder("test:source stone", "test:source only in source", "test:target stone");
    }

    @Test
    void newerDocumentsAreKeptUnlessForced() throws Exception {
        add(blocks, block("stone").append("value", "file"));
        blockType.export(dataPath, WORLD, true, true);
        // Without milliseconds the text of the timestamp is shorter and compared wrongly
        blocks.documents
                .getFirst()
                .append("value", "database")
                .append("updatedAt", Date.from(Instant.parse("2026-05-04T10:00:01Z")));

        assertThat(blockType
                        .importData(dataPath, WORLD, definition, false, true)
                        .imported())
                .isZero();
        assertThat(blocks.documents).extracting(doc -> doc.get("value")).containsExactly("database");

        blockType.importData(dataPath, WORLD, definition, true, true);
        assertThat(blocks.documents).extracting(doc -> doc.get("value")).containsExactly("file");
    }

    @Test
    void nothingIsRemovedIfAFileFails() throws Exception {
        add(blocks, block("stone"));
        blockType.export(dataPath, WORLD, true, true);
        Files.writeString(dataPath.resolve("blocktypes/broken.yaml"), "name: [");
        add(blocks, block("wood"));

        var result = blockType.importData(dataPath, WORLD, definition, true, true);

        assertThat(result.failures()).singleElement().asString().contains("broken.yaml");
        assertThat(result.deleted()).isZero();
        assertThat(blocks.documents).hasSize(2);
    }

    @Test
    void nothingIsRemovedWithoutFiles() throws Exception {
        add(blocks, block("stone"));
        Files.createDirectories(dataPath.resolve("blocktypes"));

        blockType.importData(dataPath, WORLD, definition, true, true);

        assertThat(blocks.documents).hasSize(1);
    }

    @Test
    void twoFilesForOneDocumentAreAFailure() throws Exception {
        add(blocks, block("stone"));
        blockType.export(dataPath, WORLD, true, true);
        Files.copy(dataPath.resolve("blocktypes/stone.yaml"), dataPath.resolve("blocktypes/stone2.yaml"));

        assertThat(blockType.importData(dataPath, WORLD, definition, true, true).failures())
                .hasSize(1);
    }

    @Test
    void exportReplacesFilesWithAnotherNameForTheSameDocument() throws Exception {
        add(blocks, block("stone"));
        Files.createDirectories(dataPath.resolve("blocktypes"));
        Files.writeString(dataPath.resolve("blocktypes/old.yaml"), "name: stone\n");
        Files.writeString(dataPath.resolve("blocktypes/wood.yaml"), "name: wood\n");

        blockType.export(dataPath, WORLD, true, false);
        assertThat(files()).containsExactly("blocktypes/stone.yaml", "blocktypes/wood.yaml");

        blockType.export(dataPath, WORLD, true, true);
        assertThat(files()).containsExactly("blocktypes/stone.yaml");
    }

    @Test
    void namesWhichDifferOnlyInCaseGetTheirOwnFile() throws Exception {
        add(blocks, block("Stone"));
        add(blocks, block("stone"));
        add(blocks, block("a:b"));
        add(blocks, block("a_b"));

        blockType.export(dataPath, WORLD, true, true);
        List<String> first = files();
        blockType.export(dataPath, WORLD, true, true);

        assertThat(first).hasSize(4);
        assertThat(files()).isEqualTo(first);
        blocks.documents.clear();
        blockType.importData(dataPath, WORLD, definition, true, true);
        assertThat(blocks.documents)
                .extracting(doc -> doc.get("name"))
                .containsExactlyInAnyOrder("Stone", "stone", "a:b", "a_b");
    }

    @Test
    void namesCannotLeaveTheDirectory() throws Exception {
        add(blocks, block(".."));
        add(blocks, block("../../evil"));

        var result = blockType.export(dataPath.resolve("data"), WORLD, true, true);

        assertThat(result.failures()).hasSize(1);
        assertThat(files()).containsExactly("data/blocktypes/.._.._evil.yaml");
    }

    @Test
    void numericNamesOfOldFilesAreTakenFromTheFileName() throws Exception {
        Files.createDirectories(dataPath.resolve("blocktypes"));
        Files.writeString(dataPath.resolve("blocktypes/007.yaml"), "name: 007\n_schema: 1.1.0\n");

        blockType.importData(dataPath, WORLD, definition, true, true);

        assertThat(blocks.documents)
                .singleElement()
                .satisfies(doc -> assertThat(doc).containsEntry("name", "007").doesNotContainKey("_schema"));
    }

    @Test
    void variantsOfHexGridsPerEpochGetTheirOwnFile() throws Exception {
        InMemoryDocumentStore store = new InMemoryDocumentStore("worldId", "position", "epoches");
        ResourceSyncType type = new HexGridResourceSyncType(mock(WHexGridService.class, delegatesTo(store)), documents);
        for (List<Integer> epochs : List.of(List.of(0), List.of(2, 1), List.of(3))) {
            add(store, new Document("position", "0;0").append("epoches", epochs));
        }

        assertThat(type.export(dataPath, WORLD, true, true).failures()).isEmpty();

        assertThat(files()).containsExactly("hexgrids/0;0.yaml", "hexgrids/0;0@1-2.yaml", "hexgrids/0;0@3.yaml");
        assertThat(type.importData(dataPath, WORLD, definition, true, true).failures())
                .isEmpty();
        assertThat(store.documents).hasSize(3);

        Files.writeString(dataPath.resolve("hexgrids/other.yaml"), "position: 0;0\nepoches: [3, 4]\n");
        assertThat(type.importData(dataPath, WORLD, definition, true, true).failures())
                .hasSize(1);
    }

    @Test
    void itemPositionsAreStoredByPlace() throws Exception {
        InMemoryDocumentStore store = new InMemoryDocumentStore(
                "worldId", "publicData.position.x", "publicData.position.y", "publicData.position.z");
        ResourceSyncType type =
                new ItemPositionResourceSyncType(mock(WItemPositionService.class, delegatesTo(store)), documents);
        add(store, item(1.0, -2.5));
        add(store, item(2.0, 3.0));
        Files.createDirectories(dataPath.resolve("itempositions"));
        Files.writeString(
                dataPath.resolve("itempositions/6894f0.yaml"),
                "itemId: apple\npublicData:\n  position:\n    x: 1.0\n    y: 64.0\n    z: -2.5\n");

        type.export(dataPath, WORLD, true, true);

        assertThat(files()).containsExactly("itempositions/1_64_-2.5.yaml", "itempositions/2_64_3.yaml");
    }

    @Test
    void namesMayContainSeparators() throws Exception {
        InMemoryDocumentStore store = new InMemoryDocumentStore("worldId", "collection", "name");
        ResourceSyncType type =
                new AnythingResourceSyncType(mock(WAnythingService.class, delegatesTo(store)), documents);
        add(store, new Document("collection", "npc").append("name", "farmer/default/de"));
        add(store, new Document("collection", "npc").append("name", "lore:world"));

        assertThat(type.export(dataPath, WORLD, true, true).failures()).isEmpty();
        type.importData(dataPath, WORLD, definition, true, true);

        assertThat(files()).containsExactly("anything/npc/farmer_default_de.yaml", "anything/npc/lore_world.yaml");
        assertThat(store.documents).hasSize(2);
    }

    @Test
    void readOnlyDocumentsAreNotRemoved() throws Exception {
        InMemoryDocumentStore store = new InMemoryDocumentStore("worldId", "documentId");
        ResourceSyncType type =
                new DocumentResourceSyncType(mock(WDocumentService.class, delegatesTo(store)), documents);
        add(store, new Document("collection", "lore").append("documentId", "a"));
        type.export(dataPath, WORLD, true, true);
        add(store, new Document("documentId", "b").append("readOnly", true));
        add(store, new Document("documentId", "c"));

        type.importData(dataPath, WORLD, definition, true, true);

        assertThat(store.documents).extracting(doc -> doc.get("documentId")).containsExactlyInAnyOrder("a", "b");
    }

    @Test
    void failedWritesAreReported() throws Exception {
        WBlockTypeService broken = mock(WBlockTypeService.class);
        add(blocks, block("stone"));
        blockType.export(dataPath, WORLD, true, true);
        when(broken.upsertDocument(any())).thenThrow(new IllegalStateException("no connection"));

        var result =
                new BlockTypeResourceSyncType(broken, documents).importData(dataPath, WORLD, definition, true, true);

        assertThat(result.imported()).isZero();
        assertThat(result.failures()).singleElement().asString().contains("no connection");
    }

    private static Document block(String name) {
        return new Document("name", name).append("publicData", new Document("_id", name));
    }

    private static Document item(double x, double z) {
        Document position = new Document("x", x).append("y", 64.0).append("z", z);
        return new Document("itemId", "apple").append("publicData", new Document("position", position));
    }

    private static void add(InMemoryDocumentStore store, Document doc) {
        doc.putIfAbsent("worldId", WORLD.getId());
        doc.append("_id", new ObjectId()).append("createdAt", CHANGED).append("updatedAt", CHANGED);
        store.documents.add(doc);
    }

    private Document withoutId(Document doc) {
        Document result = new Document(doc);
        result.remove("_id");
        return result;
    }

    private List<String> files() throws IOException {
        try (Stream<Path> paths = Files.walk(dataPath)) {
            return paths.filter(Files::isRegularFile)
                    .map(path -> dataPath.relativize(path).toString())
                    .sorted()
                    .toList();
        }
    }
}
