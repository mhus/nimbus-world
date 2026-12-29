package de.mhus.nimbus.world.shared.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WDocument;
import de.mhus.nimbus.world.shared.world.WDocumentService;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DocumentTextServiceTest {

    private static final WorldId WORLD = WorldId.of("ymir:Mist").orElseThrow();
    private static final DocumentPath PATH = new DocumentPath("lore", "mill");

    @Mock
    private WDocumentService documentService;

    @InjectMocks
    private DocumentTextService service;

    private WDocument document;

    @BeforeEach
    void setUp() {
        document = WDocument.builder()
                .worldId("ymir:Mist")
                .collection("lore")
                .documentId("id-1")
                .name("mill")
                .title("Mill")
                .content("one\ntwo\nthree\n")
                .build();
        lenient().when(documentService.findByPath(WORLD, PATH)).thenReturn(Optional.of(document));
        lenient()
                .when(documentService.findByDocumentId(WORLD, "lore", "id-1"))
                .thenAnswer(call -> Optional.of(document));
    }

    @Test
    void readsWholeLinesAndPages() {
        var first = service.read(WORLD, "lore/mill", null, null, 9, false);
        assertThat(first.content()).isEqualTo("one\ntwo\n");
        assertThat(first.nextStartLine()).isEqualTo(3);

        var rest = service.read(WORLD, "lore/mill", first.nextStartLine(), null, null, true);
        assertThat(rest.content()).isEqualTo("3\tthree\n");
        assertThat(rest.nextStartLine()).isNull();
        assertThat(rest.contentHash()).isEqualTo(first.contentHash());

        assertThat(service.read(WORLD, "lore/mill", 2, 1, null, false).content())
                .isEqualTo("two\n");
        assertThatThrownBy(() -> service.read(WORLD, "lore/mill", 4, null, null, false))
                .hasMessageContaining("3 lines");
    }

    @Test
    void readsBeginningOfTooLongLine() {
        var excerpt = service.read(WORLD, "lore/mill", 3, null, 2, false);

        assertThat(excerpt.content()).isEqualTo("th");
        assertThat(excerpt.cutLine()).isEqualTo(3);
        assertThat(excerpt.nextStartLine()).isNull();
    }

    @Test
    void readsEmptyDocument() {
        document.setContent(null);

        assertThat(service.read(WORLD, "lore/mill", null, null, null, false).content())
                .isEmpty();
    }

    @Test
    void overwriteNeedsCurrentHash() {
        var request = DocumentTextService.WriteRequest.builder().content("new");

        assertThatThrownBy(() -> service.write(WORLD, "lore/mill", request.build()))
                .isInstanceOf(DocumentConflictException.class)
                .hasMessageContaining("already exists");
        assertThatThrownBy(() -> service.write(
                        WORLD, "lore/mill", request.expectedHash("stale").build()))
                .isInstanceOf(DocumentConflictException.class)
                .hasMessageContaining("changed since");
        verify(documentService, never()).updateIfUnchanged(any());

        String hash = DocumentText.of(document.getContent()).hash();
        var result = service.write(
                WORLD, "lore/mill", request.expectedHash(hash).summary("s").build());
        assertThat(result.created()).isFalse();
        assertThat(document.getContent()).isEqualTo("new");
        assertThat(document.getTitle()).isEqualTo("Mill");
        assertThat(document.getSummary()).isEqualTo("s");
    }

    @Test
    void createsMissingDocument() {
        DocumentPath path = new DocumentPath("lore", "people/henrik");
        when(documentService.findByPath(WORLD, path)).thenReturn(Optional.empty());
        when(documentService.create(eq(WORLD), eq(path), any())).thenAnswer(call -> {
            WDocument created = WDocument.builder()
                    .worldId("ymir:Mist")
                    .collection("lore")
                    .name("people/henrik")
                    .build();
            call.<Consumer<WDocument>>getArgument(2).accept(created);
            assertThat(created.getTitle()).isEqualTo("henrik");
            assertThat(created.getFormat()).isEqualTo("markdown");
            assertThat(created.getContent()).isEqualTo("x");
            return created;
        });

        var result = service.write(
                WORLD,
                "lore/people/henrik",
                DocumentTextService.WriteRequest.builder().content("x").build());

        assertThat(result.created()).isTrue();
        assertThat(result.path()).isEqualTo("lore/people/henrik");
    }

    @Test
    void editReturnsChainableHash() {
        var first = service.edit(WORLD, "lore/mill", null, text -> text.replace("two", "2", false));
        var second = service.edit(WORLD, "lore/mill", first.contentHash(), text -> text.append("four"));

        assertThat(document.getContent()).isEqualTo("one\n2\nthree\nfour\n");
        assertThat(second.totalLines()).isEqualTo(4);
        assertThatThrownBy(() -> service.edit(WORLD, "lore/mill", first.contentHash(), text -> text.append("x")))
                .isInstanceOf(DocumentConflictException.class);
    }

    @Test
    void listsRowsWithPathAndLimit() {
        when(documentService.findSummaries(eq(WORLD), eq("lore"), eq(""), anyInt()))
                .thenReturn(List.of(summary("id-1", "mill", 14), summary("id-2", "mill", 3)));

        var listing = service.list(WORLD, "lore", 1);

        assertThat(listing.truncated()).isTrue();
        assertThat(listing.documents()).singleElement().satisfies(row -> {
            assertThat(row.path()).isEqualTo("lore/mill");
            assertThat(row.contentLength()).isEqualTo(14);
            assertThat(row.readOnly()).isNull();
        });
        // The older document with the same name stays reachable by its id
        assertThat(service.list(WORLD, "lore", 1000).documents())
                .extracting(DocumentTextService.Row::path)
                .containsExactly("lore/mill", "lore/id-2");
    }

    @Test
    void searchHonoursLimitContextAndSize() {
        when(documentService.findSummaries(eq(WORLD), eq("lore"), eq("mi"), anyInt()))
                .thenReturn(List.of(summary("id-0", "big", 5_000_000), summary("id-1", "mill", 14)));

        var all = service.search(
                WORLD,
                DocumentTextService.SearchRequest.builder()
                        .path("lore/mi")
                        .pattern("T")
                        .ignoreCase(true)
                        .contextLines(1)
                        .limit(1)
                        .build());
        assertThat(all.matches())
                .containsExactly(new DocumentTextService.Match("lore/mill", 2, "1\tone\n2\ttwo\n3\tthree\n"));
        assertThat(all.truncated()).isTrue();
        assertThat(all.skippedDocuments()).isEqualTo(1);

        var paths = service.search(
                WORLD,
                DocumentTextService.SearchRequest.builder()
                        .path("lore/mi")
                        .pattern("t")
                        .pathsOnly(true)
                        .build());
        assertThat(paths.paths()).containsExactly("lore/mill");
        assertThat(paths.matches()).isNull();
    }

    @Test
    void regexStopsAtDeadline() {
        String line = "x".repeat(5_000);
        Pattern pattern = Pattern.compile("y");

        assertThat(RegexGuard.find(pattern, line, System.nanoTime() + 60_000_000_000L))
                .isFalse();
        assertThatThrownBy(() -> RegexGuard.find(pattern, line, System.nanoTime() - 1))
                .hasMessageContaining("too long");
    }

    private static WDocumentSummary summary(String id, String name, long length) {
        return new WDocumentSummary(id, "lore", name, "Mill", null, null, null, null, null, length, null);
    }
}
