package de.mhus.nimbus.world.shared.document;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;

/**
 * Pure text operations on a document body. Immutable: every edit returns a new
 * instance. Lines are 1-based; a trailing line break ends the last line and does
 * not open another empty one. Untouched lines keep their own line break.
 */
public final class DocumentText {

    /** A shortened digest is enough to detect changes and is cheap to pass around. */
    private static final int HASH_LENGTH = 16;

    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|\n|\r");
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})[ \\t]+(\\S.*)$");
    private static final Pattern CLOSING_HASHES = Pattern.compile("[ \\t]#+$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final String FRONT_MATTER = "---";

    private final String body;
    /** Lines including their line break. */
    private final List<String> lines;

    private DocumentText(String body) {
        this.body = body;
        this.lines = splitLines(body);
    }

    /** A markdown heading, {@code line} is 1-based, {@code level} is 1..6. */
    public record Heading(int line, int level, String title) {}

    public static DocumentText of(String body) {
        return new DocumentText(body == null ? "" : body);
    }

    public String body() {
        return body;
    }

    public int lineCount() {
        return lines.size();
    }

    /** Line without its line break. */
    public String line(int number) {
        return stripBreak(lines.get(number - 1));
    }

    /** Line including its line break (none for an unterminated last line). */
    String rawLine(int number) {
        return lines.get(number - 1);
    }

    /** Change token of the complete body. */
    public String hash() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, HASH_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** Markdown headings; those in code fences and front matter are ignored. */
    public List<Heading> outline() {
        List<Heading> headings = new ArrayList<>();
        String openFence = null;
        for (int number = firstLineAfterFrontMatter(); number <= lines.size(); number++) {
            String text = line(number);
            Matcher fence = FENCE.matcher(text);
            if (fence.matches()) {
                String marker = fence.group(1);
                if (openFence == null) {
                    openFence = marker;
                } else if (marker.charAt(0) == openFence.charAt(0)
                        && marker.length() >= openFence.length()
                        && fence.group(2).isBlank()) {
                    openFence = null;
                }
                continue;
            }
            Matcher heading = HEADING.matcher(text);
            if (openFence == null && heading.matches()) {
                String title = CLOSING_HASHES
                        .matcher(heading.group(2).strip())
                        .replaceFirst("")
                        .strip();
                headings.add(new Heading(number, heading.group(1).length(), title));
            }
        }
        return headings;
    }

    /**
     * Replace an exact text. It must be unique unless {@code all} is set.
     */
    public DocumentText replace(String oldText, String newText, boolean all) {
        if (StringUtils.isEmpty(oldText)) {
            throw new IllegalArgumentException("oldText must not be empty");
        }
        if (newText == null) {
            throw new IllegalArgumentException("newText is required (use an empty text to delete)");
        }
        if (oldText.equals(newText)) {
            throw new IllegalArgumentException("oldText and newText are identical");
        }
        int count = StringUtils.countMatches(body, oldText);
        if (count == 0) {
            throw new IllegalArgumentException("oldText not found, it must match exactly including whitespace");
        }
        if (count > 1 && !all) {
            throw new IllegalArgumentException("oldText occurs " + count
                    + " times, add surrounding text to make it unique or set replaceAll=true");
        }
        return of(body.replace(oldText, newText));
    }

    /**
     * Replace the lines {@code from..to} (inclusive). {@code to = from - 1}
     * inserts before {@code from}; an empty content deletes the lines.
     */
    public DocumentText replaceLines(int from, int to, String content) {
        if (content == null) {
            throw new IllegalArgumentException("content is required (use an empty text to delete)");
        }
        if (from < 1 || from > lines.size() + 1) {
            throw new IllegalArgumentException(
                    "fromLine " + from + " is out of range, the document has " + lines.size() + " lines");
        }
        if (to < from - 1 || to > lines.size()) {
            throw new IllegalArgumentException("toLine " + to + " is out of range, allowed is " + (from - 1) + " to "
                    + lines.size() + " (fromLine - 1 inserts)");
        }

        String lineBreak = lineBreak();
        boolean terminated = lines.isEmpty() || hasBreak(lines.getLast());

        List<String> result = new ArrayList<>(lines.subList(0, from - 1));
        List<String> added = splitLines(content);
        if (!added.isEmpty() && !result.isEmpty() && !hasBreak(result.getLast())) {
            result.set(result.size() - 1, result.getLast() + lineBreak);
        }
        for (String line : added) {
            result.add(stripBreak(line) + lineBreak);
        }
        result.addAll(lines.subList(to, lines.size()));

        if (!terminated && !result.isEmpty()) {
            result.set(result.size() - 1, stripBreak(result.getLast()));
        }
        return of(String.join("", result));
    }

    /** Add lines at the end of the document. */
    public DocumentText append(String content) {
        requireContent(content);
        return replaceLines(lines.size() + 1, lines.size(), content);
    }

    /**
     * Insert lines into the section of a heading. A section ends before the next
     * heading of the same or a higher level.
     *
     * @param title   exact heading title without the leading hashes
     * @param level   heading level, only needed to tell equal titles apart
     * @param atStart directly below the heading instead of after the last
     *                non-blank line of the section
     */
    public DocumentText insertIntoSection(String title, Integer level, boolean atStart, String content) {
        requireContent(content);
        String wanted = StringUtils.trimToEmpty(title);
        List<Heading> headings = outline();
        List<Heading> matches = headings.stream()
                .filter(h -> h.title().equals(wanted))
                .filter(h -> level == null || h.level() == level)
                .toList();
        if (matches.isEmpty()) {
            throw new IllegalArgumentException("Heading '" + wanted + "' not found, doc_outline lists all headings");
        }
        if (matches.size() > 1) {
            throw new IllegalArgumentException("Heading '" + wanted + "' is not unique, it is on lines "
                    + matches.stream()
                            .map(h -> h.line() + " (level " + h.level() + ")")
                            .toList()
                    + ", pass level or use doc_replace_lines");
        }

        Heading heading = matches.getFirst();
        int insertAt = heading.line() + 1;
        if (!atStart) {
            int end = headings.stream()
                    .filter(h -> h.line() > heading.line() && h.level() <= heading.level())
                    .mapToInt(Heading::line)
                    .findFirst()
                    .orElse(lines.size() + 1);
            while (end > insertAt && line(end - 1).isBlank()) {
                end--;
            }
            insertAt = end;
        }
        return replaceLines(insertAt, insertAt - 1, content);
    }

    private static void requireContent(String content) {
        if (StringUtils.isEmpty(content)) {
            throw new IllegalArgumentException("content must not be empty");
        }
    }

    private int firstLineAfterFrontMatter() {
        if (!lines.isEmpty() && FRONT_MATTER.equals(line(1).strip())) {
            for (int number = 2; number <= lines.size(); number++) {
                if (FRONT_MATTER.equals(line(number).strip())) {
                    return number + 1;
                }
            }
        }
        return 1;
    }

    private String lineBreak() {
        Matcher matcher = LINE_BREAK.matcher(body);
        return matcher.find() ? matcher.group() : "\n";
    }

    private static List<String> splitLines(String text) {
        List<String> result = new ArrayList<>();
        Matcher matcher = LINE_BREAK.matcher(text);
        int start = 0;
        while (matcher.find()) {
            result.add(text.substring(start, matcher.end()));
            start = matcher.end();
        }
        if (start < text.length()) {
            result.add(text.substring(start));
        }
        return result;
    }

    private static boolean hasBreak(String line) {
        return line.endsWith("\n") || line.endsWith("\r");
    }

    private static String stripBreak(String line) {
        return StringUtils.stripEnd(line, "\r\n");
    }
}
