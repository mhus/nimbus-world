package de.mhus.nimbus.world.shared.document;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WDocument;
import de.mhus.nimbus.world.shared.world.WDocumentService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Reads and edits documents in small parts, made for agents: results are bounded,
 * edits only need the changed text, and a content hash detects that a document
 * changed since it was read.
 */
@Service
@RequiredArgsConstructor
public class DocumentTextService {

    public static final int DEFAULT_READ_CHARS = 12_000;
    public static final int MAX_READ_CHARS = 50_000;
    public static final int DEFAULT_LIST_LIMIT = 100;
    public static final int MAX_LIST_LIMIT = 500;
    public static final int DEFAULT_MATCHES = 30;
    public static final int MAX_MATCHES = 200;

    private static final int MAX_HEADINGS = 300;
    private static final int MAX_CONTEXT_LINES = 10;
    private static final int MAX_MATCH_LINE_CHARS = 300;
    private static final int MAX_SEARCHED_DOCUMENTS = 500;
    private static final long MAX_SEARCHED_CONTENT_LENGTH = 1_000_000;
    private static final Duration SEARCH_BUDGET = Duration.ofSeconds(5);

    private final WDocumentService documentService;

    /** A listed document with the path that leads to exactly this document. */
    private record Located(String path, WDocumentSummary summary) {}

    /** Listing row; {@code readOnly} is only present if set. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Row(
            String path,
            String title,
            String type,
            String format,
            String summary,
            long contentLength,
            Boolean readOnly,
            Instant updatedAt) {

        private static Row of(Located located) {
            WDocumentSummary summary = located.summary();
            return new Row(
                    located.path(),
                    summary.title(),
                    summary.type(),
                    summary.format(),
                    summary.summary(),
                    summary.contentLength(),
                    Boolean.TRUE.equals(summary.readOnly()) ? Boolean.TRUE : null,
                    summary.updatedAt());
        }
    }

    /** Rows below a path, or the collections of the world if no path was given. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Listing(String worldId, Map<String, Long> collections, List<Row> documents, boolean truncated) {}

    public record Outline(
            String worldId,
            String path,
            int totalLines,
            String contentHash,
            boolean truncated,
            List<DocumentText.Heading> headings) {}

    /**
     * Part of a document. {@code nextStartLine} is set if more lines follow,
     * {@code cutLine} if a single line was too long and had to be shortened.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Excerpt(
            String worldId,
            String path,
            String title,
            int startLine,
            int totalLines,
            Integer nextStartLine,
            Integer cutLine,
            String contentHash,
            String content) {}

    public record Match(String path, int line, String text) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SearchResult(
            String worldId, List<Match> matches, List<String> paths, boolean truncated, int skippedDocuments) {}

    @Builder
    public record SearchRequest(
            String path, String pattern, boolean ignoreCase, boolean pathsOnly, Integer contextLines, Integer limit) {}

    /** Whole-document write; blank meta fields keep their value. */
    @Builder
    public record WriteRequest(
            String content,
            String title,
            String type,
            String format,
            String language,
            String summary,
            String expectedHash) {}

    /** Confirmation of a write; {@code contentHash} is the token for the next edit. */
    public record WriteResult(String worldId, String path, boolean created, int totalLines, String contentHash) {}

    // ---------- read ----------

    /**
     * @param path collection, or collection plus name prefix; blank lists the collections
     */
    public Listing list(WorldId worldId, String path, Integer limit) {
        if (StringUtils.isBlank(path)) {
            return new Listing(worldId.getId(), documentService.countByCollection(worldId), null, false);
        }
        int max = bounded(limit, DEFAULT_LIST_LIMIT, MAX_LIST_LIMIT);
        List<Located> rows = findSummaries(worldId, path, max + 1);
        return new Listing(
                worldId.getId(), null, rows.stream().limit(max).map(Row::of).toList(), rows.size() > max);
    }

    public Outline outline(WorldId worldId, String path) {
        WDocument document = load(worldId, path);
        DocumentText text = DocumentText.of(document.getContent());
        List<DocumentText.Heading> headings = text.outline();
        boolean truncated = headings.size() > MAX_HEADINGS;
        return new Outline(
                document.getWorldId(),
                pathOf(document),
                text.lineCount(),
                text.hash(),
                truncated,
                truncated ? headings.subList(0, MAX_HEADINGS) : headings);
    }

    /**
     * Read whole lines until {@code maxLines} or {@code maxChars} is reached.
     */
    public Excerpt read(
            WorldId worldId, String path, Integer startLine, Integer maxLines, Integer maxChars, boolean lineNumbers) {
        WDocument document = load(worldId, path);
        DocumentText text = DocumentText.of(document.getContent());
        int total = text.lineCount();
        int start = startLine == null ? 1 : startLine;
        if (start < 1 || start > Math.max(1, total)) {
            throw new IllegalArgumentException(
                    "startLine " + start + " is out of range, the document has " + total + " lines");
        }
        int lineLimit = bounded(maxLines, Integer.MAX_VALUE, Integer.MAX_VALUE);
        int charLimit = bounded(maxChars, DEFAULT_READ_CHARS, MAX_READ_CHARS);

        StringBuilder content = new StringBuilder();
        Integer cutLine = null;
        int next = start;
        while (next <= total && next - start < lineLimit) {
            String line = lineNumbers ? next + "\t" + text.rawLine(next) : text.rawLine(next);
            if (content.length() + line.length() > charLimit) {
                if (next > start) {
                    break;
                }
                // Not even one line fits: hand out its beginning instead of nothing.
                line = StringUtils.truncate(line, charLimit);
                cutLine = next;
            }
            content.append(line);
            next++;
        }
        return new Excerpt(
                document.getWorldId(),
                pathOf(document),
                document.getTitle(),
                start,
                total,
                next <= total ? next : null,
                cutLine,
                text.hash(),
                content.toString());
    }

    /** Search line by line in all documents below a path. */
    public SearchResult search(WorldId worldId, SearchRequest request) {
        Pattern pattern = compile(request.pattern(), request.ignoreCase());
        int limit = bounded(request.limit(), DEFAULT_MATCHES, MAX_MATCHES);
        int context = request.contextLines() == null ? 0 : Math.clamp(request.contextLines(), 0, MAX_CONTEXT_LINES);
        long deadline = System.nanoTime() + SEARCH_BUDGET.toNanos();

        List<Located> candidates = findSummaries(worldId, request.path(), MAX_SEARCHED_DOCUMENTS + 1);
        boolean truncated = candidates.size() > MAX_SEARCHED_DOCUMENTS;
        List<Match> matches = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        int skipped = 0;
        for (Located located : candidates.subList(0, Math.min(candidates.size(), MAX_SEARCHED_DOCUMENTS))) {
            WDocumentSummary candidate = located.summary();
            if (candidate.contentLength() > MAX_SEARCHED_CONTENT_LENGTH) {
                skipped++;
                continue;
            }
            DocumentText text = documentService
                    .findByDocumentId(worldId, candidate.collection(), candidate.documentId())
                    .map(document -> DocumentText.of(document.getContent()))
                    .orElseGet(() -> DocumentText.of(""));
            for (int line = 1; line <= text.lineCount(); line++) {
                if (!RegexGuard.find(pattern, text.line(line), deadline)) {
                    continue;
                }
                if (matches.size() + paths.size() >= limit) {
                    return searchResult(worldId, request, matches, paths, true, skipped);
                }
                if (request.pathsOnly()) {
                    paths.add(located.path());
                    break;
                }
                matches.add(new Match(located.path(), line, matchText(text, line, context)));
            }
        }
        return searchResult(worldId, request, matches, paths, truncated, skipped);
    }

    // ---------- write ----------

    /**
     * Create a document or replace its complete content. Replacing requires the
     * hash of the current content, so nothing is overwritten unseen.
     */
    public WriteResult write(WorldId worldId, String path, WriteRequest request) {
        if (request.content() == null) {
            throw new IllegalArgumentException("content is required");
        }
        DocumentPath documentPath = DocumentPath.parse(path);
        WDocument existing = documentService.findByPath(worldId, documentPath).orElse(null);
        DocumentText text = DocumentText.of(request.content());

        if (existing == null) {
            if (StringUtils.isNotBlank(request.expectedHash())) {
                throw new DocumentConflictException(
                        "Document '" + documentPath + "' does not exist, omit expectedHash to create it");
            }
            WDocument created = documentService.create(worldId, documentPath, document -> {
                document.setTitle(StringUtils.substringAfterLast("/" + documentPath.name(), "/"));
                document.setFormat("markdown");
                applyMeta(document, request);
                document.setContent(request.content());
            });
            return result(created, true, text);
        }

        if (StringUtils.isBlank(request.expectedHash())) {
            throw new DocumentConflictException("Document '" + documentPath
                    + "' already exists. Use doc_edit for a change, or read it and pass its contentHash as"
                    + " expectedHash to replace it completely");
        }
        requireHash(existing, request.expectedHash());
        applyMeta(existing, request);
        existing.setContent(request.content());
        documentService.updateIfUnchanged(existing);
        return result(existing, false, text);
    }

    /**
     * Change the content of an existing document.
     *
     * @param expectedHash hash the change is based on, blank to skip the check
     */
    public WriteResult edit(WorldId worldId, String path, String expectedHash, UnaryOperator<DocumentText> change) {
        WDocument document = load(worldId, path);
        if (StringUtils.isNotBlank(expectedHash)) {
            requireHash(document, expectedHash);
        }
        DocumentText changed = change.apply(DocumentText.of(document.getContent()));
        document.setContent(changed.body());
        documentService.updateIfUnchanged(document);
        return result(document, false, changed);
    }

    // ---------- helper ----------

    private WDocument load(WorldId worldId, String path) {
        DocumentPath documentPath = DocumentPath.parse(path);
        return documentService
                .findByPath(worldId, documentPath)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Document '" + documentPath + "' not found in '" + worldId.getId() + "'"));
    }

    private List<Located> findSummaries(WorldId worldId, String path, int limit) {
        String value = StringUtils.trimToEmpty(path);
        String collection = StringUtils.substringBefore(value, "/");
        String namePrefix = StringUtils.substringAfter(value, "/");
        List<Located> result = new ArrayList<>();
        String previousPath = null;
        for (WDocumentSummary summary : documentService.findSummaries(worldId, collection, namePrefix, limit)) {
            // A name leads to its newest document, all others are addressed by id.
            String namePath = summary.collection() + "/" + summary.name();
            boolean byName = StringUtils.isNotBlank(summary.name()) && !namePath.equals(previousPath);
            result.add(new Located(byName ? namePath : summary.collection() + "/" + summary.documentId(), summary));
            previousPath = namePath;
        }
        return result;
    }

    private static void requireHash(WDocument document, String expectedHash) {
        if (!DocumentText.of(document.getContent()).hash().equals(expectedHash.trim())) {
            throw new DocumentConflictException(
                    "Document '" + pathOf(document) + "' changed since it was read, read it again");
        }
    }

    private static void applyMeta(WDocument document, WriteRequest request) {
        if (StringUtils.isNotBlank(request.title())) document.setTitle(request.title());
        if (StringUtils.isNotBlank(request.type())) document.setType(request.type());
        if (StringUtils.isNotBlank(request.format())) document.setFormat(request.format());
        if (StringUtils.isNotBlank(request.language())) document.setLanguage(request.language());
        if (StringUtils.isNotBlank(request.summary())) document.setSummary(request.summary());
    }

    private static WriteResult result(WDocument document, boolean created, DocumentText text) {
        return new WriteResult(document.getWorldId(), pathOf(document), created, text.lineCount(), text.hash());
    }

    private static SearchResult searchResult(
            WorldId worldId,
            SearchRequest request,
            List<Match> matches,
            List<String> paths,
            boolean truncated,
            int skipped) {
        return request.pathsOnly()
                ? new SearchResult(worldId.getId(), null, paths, truncated, skipped)
                : new SearchResult(worldId.getId(), matches, null, truncated, skipped);
    }

    private static String matchText(DocumentText text, int line, int context) {
        if (context == 0) {
            return StringUtils.abbreviate(text.line(line), MAX_MATCH_LINE_CHARS);
        }
        StringBuilder result = new StringBuilder();
        for (int i = Math.max(1, line - context); i <= Math.min(text.lineCount(), line + context); i++) {
            result.append(i)
                    .append('\t')
                    .append(StringUtils.abbreviate(text.line(i), MAX_MATCH_LINE_CHARS))
                    .append('\n');
        }
        return result.toString();
    }

    private static Pattern compile(String pattern, boolean ignoreCase) {
        if (StringUtils.isEmpty(pattern)) {
            throw new IllegalArgumentException("pattern is required");
        }
        try {
            return Pattern.compile(pattern, ignoreCase ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("Invalid regex: " + e.getMessage(), e);
        }
    }

    private static String pathOf(WDocument document) {
        return document.getCollection() + "/"
                + StringUtils.defaultIfBlank(document.getName(), document.getDocumentId());
    }

    private static int bounded(Integer value, int defaultValue, int max) {
        return value == null ? defaultValue : Math.clamp(value, 1, max);
    }
}
