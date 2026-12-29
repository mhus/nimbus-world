package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.McpWorkspaceService;
import de.mhus.nimbus.world.shared.document.DocumentTextService;
import de.mhus.nimbus.world.shared.world.WDocument;
import de.mhus.nimbus.world.shared.world.WDocumentService;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class DocumentTools implements McpToolBean {

    private static final String WORLD_ID = "World or collection, e.g. 'ymir:Mist' or '@region:ymir'";
    private static final String PATH = "Document path 'collection/name', e.g. 'lore/mill/henrik'";
    private static final String EXPECTED_HASH = "contentHash of your last read; refuses the change if it is outdated";

    private final WDocumentService documentService;
    private final DocumentTextService textService;
    private final McpWorkspaceService workspaceService;

    @Tool(
            name = "doc_list",
            description =
                    "List documents below a path with title, type and contentLength, without content. Without path: the collections of the world.")
    public DocumentTextService.Listing listDocuments(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Collection or path prefix, e.g. 'lore' or 'lore/mill'", required = false)
                    String path,
            @ToolParam(description = "Maximum rows, default 100, max 500", required = false) Integer limit) {
        return textService.list(parseWorldId(worldId), path, limit);
    }

    @Tool(
            name = "doc_outline",
            description =
                    "Markdown headings of a document with line numbers. Use it before doc_read on a long document.")
    public DocumentTextService.Outline outlineDocument(
            @ToolParam(description = WORLD_ID) String worldId, @ToolParam(description = PATH) String path) {
        return textService.outline(parseWorldId(worldId), path);
    }

    @Tool(
            name = "doc_read",
            description =
                    "Read a document or a part of it. Returns whole lines up to maxChars; if nextStartLine is set, more follows. contentHash identifies the version for later changes.")
    public DocumentTextService.Excerpt readDocument(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = PATH) String path,
            @ToolParam(description = "First line, 1-based, default 1", required = false) Integer startLine,
            @ToolParam(description = "Maximum lines", required = false) Integer maxLines,
            @ToolParam(description = "Maximum characters, default 12000, max 50000", required = false) Integer maxChars,
            @ToolParam(description = "Prefix each line with its number and a tab", required = false)
                    Boolean lineNumbers) {
        return textService.read(
                parseWorldId(worldId), path, startLine, maxLines, maxChars, Boolean.TRUE.equals(lineNumbers));
    }

    @Tool(
            name = "doc_grep",
            description = "Search documents line by line with a regex. Returns path, line number and text per match.")
    public DocumentTextService.SearchResult searchDocuments(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = "Regular expression") String pattern,
            @ToolParam(description = "Collection or path prefix, default all documents", required = false) String path,
            @ToolParam(description = "Ignore case", required = false) Boolean ignoreCase,
            @ToolParam(description = "Lines of context around a match, max 10", required = false) Integer contextLines,
            @ToolParam(description = "Return only the paths of matching documents", required = false) Boolean pathsOnly,
            @ToolParam(description = "Maximum matches, default 30, max 200", required = false) Integer limit) {
        return textService.search(
                parseWorldId(worldId),
                DocumentTextService.SearchRequest.builder()
                        .path(path)
                        .pattern(pattern)
                        .ignoreCase(Boolean.TRUE.equals(ignoreCase))
                        .contextLines(contextLines)
                        .pathsOnly(Boolean.TRUE.equals(pathsOnly))
                        .limit(limit)
                        .build());
    }

    @Tool(
            name = "doc_write",
            description =
                    "Create a document. To replace the whole content of an existing one, pass its current contentHash as expectedHash; for smaller changes use doc_edit. Omitted meta fields keep their value.")
    public DocumentTextService.WriteResult writeDocument(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = PATH) String path,
            @ToolParam(description = "Complete content") String content,
            @ToolParam(description = "Display title", required = false) String title,
            @ToolParam(description = "Document type, e.g. 'lore', 'quest', 'npc'", required = false) String type,
            @ToolParam(description = "Short summary", required = false) String summary,
            @ToolParam(description = "Format, default 'markdown'", required = false) String format,
            @ToolParam(description = "Language code, e.g. 'de'", required = false) String language,
            @ToolParam(description = "contentHash of the version to replace", required = false) String expectedHash) {
        log.debug("MCP: Write document: worldId={}, path={}", worldId, path);
        return textService.write(
                workspaceService.requireWorld(worldId),
                path,
                DocumentTextService.WriteRequest.builder()
                        .content(content)
                        .title(title)
                        .type(type)
                        .summary(summary)
                        .format(format)
                        .language(language)
                        .expectedHash(expectedHash)
                        .build());
    }

    @Tool(
            name = "doc_edit",
            description =
                    "Replace an exact text in a document. oldText must be unique, so quote just enough to identify the place.")
    public DocumentTextService.WriteResult editDocument(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = PATH) String path,
            @ToolParam(description = "Text to replace") String oldText,
            @ToolParam(description = "New text, empty to delete") String newText,
            @ToolParam(description = "Replace all occurrences", required = false) Boolean replaceAll,
            @ToolParam(description = EXPECTED_HASH, required = false) String expectedHash) {
        log.debug("MCP: Edit document: worldId={}, path={}", worldId, path);
        return textService.edit(
                parseWorldId(worldId),
                path,
                expectedHash,
                text -> text.replace(oldText, newText, Boolean.TRUE.equals(replaceAll)));
    }

    @Tool(
            name = "doc_replace_lines",
            description =
                    "Replace the lines fromLine..toLine (inclusive). toLine = fromLine - 1 inserts before fromLine, empty content deletes. Line numbers shift after each change, therefore expectedHash is required.")
    public DocumentTextService.WriteResult replaceDocumentLines(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = PATH) String path,
            @ToolParam(description = "First line, 1-based") int fromLine,
            @ToolParam(description = "Last line") int toLine,
            @ToolParam(description = "New lines") String content,
            @ToolParam(description = "contentHash of the version the line numbers belong to") String expectedHash) {
        log.debug("MCP: Replace lines: worldId={}, path={}, lines={}-{}", worldId, path, fromLine, toLine);
        if (Strings.isBlank(expectedHash)) {
            throw new McpToolException("expectedHash is required");
        }
        return textService.edit(
                parseWorldId(worldId), path, expectedHash, text -> text.replaceLines(fromLine, toLine, content));
    }

    @Tool(
            name = "doc_insert_section",
            description = "Insert lines into the section of a markdown heading, by default at the end of the section.")
    public DocumentTextService.WriteResult insertIntoSection(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = PATH) String path,
            @ToolParam(description = "Exact heading title without #") String heading,
            @ToolParam(description = "Lines to insert") String content,
            @ToolParam(description = "Heading level 1-6, only if the title is not unique", required = false)
                    Integer level,
            @ToolParam(description = "Insert directly below the heading", required = false) Boolean atStart,
            @ToolParam(description = EXPECTED_HASH, required = false) String expectedHash) {
        log.debug("MCP: Insert into section: worldId={}, path={}, heading={}", worldId, path, heading);
        return textService.edit(
                parseWorldId(worldId),
                path,
                expectedHash,
                text -> text.insertIntoSection(heading, level, Boolean.TRUE.equals(atStart), content));
    }

    @Tool(name = "doc_append", description = "Add lines at the end of a document.")
    public DocumentTextService.WriteResult appendToDocument(
            @ToolParam(description = WORLD_ID) String worldId,
            @ToolParam(description = PATH) String path,
            @ToolParam(description = "Lines to add") String content,
            @ToolParam(description = EXPECTED_HASH, required = false) String expectedHash) {
        log.debug("MCP: Append to document: worldId={}, path={}", worldId, path);
        return textService.edit(parseWorldId(worldId), path, expectedHash, text -> text.append(content));
    }

    private static WorldId parseWorldId(String worldId) {
        return WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));
    }

    @Tool(
            name = "search_readme",
            description =
                    "Search README/HowTo documents by title or content. Documents are stored in the Nimbus shared collection under collection 'mcp'.")
    public Map<String, Object> searchReadme(
            @ToolParam(description = "Search query for title or content") String query) {
        log.debug("MCP: Search readme: query={}", query);

        if (Strings.isBlank(query)) {
            throw new McpToolException("query parameter is required");
        }

        WorldId nimbusShared = WorldId.of(WorldId.COLLECTION_SHARED, "n")
                .orElseThrow(() -> new McpToolException("Failed to create Nimbus shared worldId"));

        List<WDocument> allDocs = documentService.findByCollection(nimbusShared, "mcp");

        String queryLower = query.toLowerCase(Locale.ROOT);
        List<WDocument> filtered = allDocs.stream()
                .filter(doc -> {
                    boolean matchTitle = doc.getTitle() != null
                            && doc.getTitle().toLowerCase(Locale.ROOT).contains(queryLower);
                    boolean matchContent = doc.getContent() != null
                            && doc.getContent().toLowerCase(Locale.ROOT).contains(queryLower);
                    return matchTitle || matchContent;
                })
                .collect(Collectors.toList());

        List<Map<String, Object>> results = filtered.stream()
                .map(doc -> {
                    Map<String, Object> dto = new HashMap<>();
                    dto.put("name", doc.getName());
                    dto.put("title", doc.getTitle());
                    dto.put("summary", doc.getSummary());
                    return dto;
                })
                .collect(Collectors.toList());

        log.debug("MCP: Found {} documents matching query '{}'", results.size(), query);

        return Map.of(
                "documents", results,
                "count", results.size(),
                "query", query);
    }

    @Tool(
            name = "get_readme",
            description = "Get a specific README/HowTo document by name. Returns the full document including content.")
    public Map<String, Object> getReadme(@ToolParam(description = "Document name (technical identifier)") String name) {
        log.debug("MCP: Get readme: name={}", name);

        if (Strings.isBlank(name)) {
            throw new McpToolException("name parameter is required");
        }

        WorldId nimbusShared = WorldId.of(WorldId.COLLECTION_SHARED, "n")
                .orElseThrow(() -> new McpToolException("Failed to create Nimbus shared worldId"));

        Optional<WDocument> docOpt = documentService.findByName(nimbusShared, "mcp", name);

        if (docOpt.isEmpty()) {
            throw new McpToolException("document not found: " + name);
        }

        WDocument doc = docOpt.get();

        Map<String, Object> result = new HashMap<>();
        result.put("name", doc.getName());
        result.put("title", doc.getTitle());
        result.put("summary", doc.getSummary());
        result.put("content", doc.getContent());
        result.put("format", doc.getFormat());
        result.put("language", doc.getLanguage());
        result.put("type", doc.getType());
        result.put("createdAt", doc.getCreatedAt());
        result.put("updatedAt", doc.getUpdatedAt());

        return result;
    }
}
