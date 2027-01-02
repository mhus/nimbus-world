package de.mhus.nimbus.world.control.service.sync;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * A directory with the files of one type. Assigns the file names of one export run: names of documents
 * cannot leave the directory and two documents never share a file, also not on file systems which ignore the case.
 */
public class SyncDirectory {

    private static final int HASH_LENGTH = 8;

    private final Path root;
    private final Map<String, Path> claimed = new HashMap<>();

    public SyncDirectory(Path root) {
        this.root = root;
    }

    public Path root() {
        return root;
    }

    public boolean exists() {
        return Files.isDirectory(root);
    }

    /**
     * Assigns a file for a document and creates its parent directories.
     *
     * @param names  subdirectories and file name without suffix
     * @param suffix file suffix
     */
    public Path claim(List<String> names, String suffix) throws IOException {
        Path file = assign(names, suffix);
        Files.createDirectories(file.getParent());
        return file;
    }

    /** Assigns a subdirectory and creates it. */
    public SyncDirectory claimDirectory(String name) throws IOException {
        Path directory = assign(List.of(name), "");
        Files.createDirectories(directory);
        return new SyncDirectory(directory);
    }

    private Path assign(List<String> names, String suffix) {
        Path parent = root;
        for (String name : names.subList(0, names.size() - 1)) {
            parent = parent.resolve(safeName(name));
        }
        String name = safeName(names.getLast());
        Path path = parent.resolve(name + suffix);
        if (claimed.containsKey(keyOf(path))) {
            String hash = DigestUtils.sha256Hex(String.join("\n", names).getBytes(StandardCharsets.UTF_8));
            path = parent.resolve(name + "~" + hash.substring(0, HASH_LENGTH) + suffix);
        }
        if (claimed.putIfAbsent(keyOf(path), path) != null) {
            throw new IllegalArgumentException("Two documents for the file " + root.relativize(path));
        }
        return path;
    }

    /** Whether the file or directory was assigned in this run. */
    public boolean isClaimed(Path path) throws IOException {
        Path assigned = claimed.get(keyOf(path));
        return assigned != null
                && (assigned.equals(path) || (Files.exists(assigned) && Files.isSameFile(assigned, path)));
    }

    /** All files with the suffix in all subdirectories in a stable order, no links. */
    public List<Path> files(String suffix) throws IOException {
        if (!exists()) {
            return List.of();
        }
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .toList();
        }
    }

    /** The direct subdirectories in a stable order, no links. */
    public List<SyncDirectory> directories() throws IOException {
        if (!exists()) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(root)) {
            return paths.filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .sorted()
                    .map(SyncDirectory::new)
                    .toList();
        }
    }

    /** Deletes the directory with everything in it. */
    public void delete() throws IOException {
        List<Path> content;
        try (Stream<Path> paths = Files.walk(root)) {
            content = paths.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : content) {
            Files.delete(path);
        }
    }

    /** Deletes the parent directories of a deleted file which are empty now. */
    public void deleteEmptyParents(Path file) throws IOException {
        for (Path directory = file.getParent();
                directory != null && !directory.equals(root) && directory.startsWith(root);
                directory = directory.getParent()) {
            try (Stream<Path> entries = Files.list(directory)) {
                if (entries.findAny().isPresent()) {
                    return;
                }
            }
            Files.delete(directory);
        }
    }

    private String keyOf(Path path) {
        return root.relativize(path).toString().toLowerCase(Locale.ROOT);
    }

    private static String safeName(String name) {
        if (StringUtils.isBlank(name) || ".".equals(name) || "..".equals(name)) {
            throw new IllegalArgumentException("Not usable as file name: '" + name + "'");
        }
        return name.replaceAll("[:/\\\\\\p{Cntrl}]", "_");
    }
}
