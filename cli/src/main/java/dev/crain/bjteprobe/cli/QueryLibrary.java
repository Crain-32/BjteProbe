package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.query.text.Library;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Where {@code import def a from "f.query"} finds {@code f.query}: the importing file's directory, then each
 * {@code --path} directory in order. For the query itself, the importing file's directory is the query file's (the
 * working directory for a query read from standard input). A nested import resolves relative to the file that writes
 * it: {@code p1/lib.query}'s {@code import def found from "deeper.query"} reads {@code p1/deeper.query} before any
 * {@code --path}, whatever the query file's directory holds.
 *
 * <p>Each file read has an id ({@link Library.Source#id()}), which the checker is given back as the importer of the
 * file's own imports, and by which it finds an import cycle: the file's real path (absolute, normalised, symbolic links
 * resolved), so two names for one file are one file, and a cycle through {@code ../} or a link is still a cycle. A
 * missing file and a cycle are the engine's errors ({@code UNKNOWN_FILE}, {@code IMPORT_CYCLE}), which name each file
 * as its import wrote it.
 */
public final class QueryLibrary implements Library {
    private final Path queryDirectory;
    private final List<Path> paths;

    /** Imports resolved from {@code queryDirectory}, then each of {@code paths}. */
    public QueryLibrary(Path queryDirectory, List<Path> paths) {
        this.queryDirectory = queryDirectory;
        this.paths = List.copyOf(paths);
    }

    /** The directories searched for the query's own imports, in order: the query's directory, then each {@code --path}. */
    public List<Path> roots() {
        List<Path> all = new ArrayList<>();
        all.add(queryDirectory);
        all.addAll(paths);
        return List.copyOf(all);
    }

    /** The file an import of {@code file} in the query itself names: the first that exists under {@link #roots()}. */
    public Optional<Path> resolve(String file) {
        return resolve(file, Optional.empty());
    }

    /**
     * The file an import of {@code file} names when the file with id {@code importer} writes it (empty for the query
     * itself): the first that exists in the importer's directory, then each {@code --path}. Absolute, and normalised
     * where that names the same file.
     */
    public Optional<Path> resolve(String file, Optional<String> importer) {
        List<Path> directories = new ArrayList<>();
        directories.add(importer.flatMap(QueryLibrary::directoryOf).orElse(queryDirectory));
        directories.addAll(paths);
        for (Path directory : directories) {
            Path candidate;
            try {
                candidate = directory.resolve(file);
            } catch (InvalidPathException e) {
                return Optional.empty();
            }
            if (Files.isRegularFile(candidate)) {
                return Optional.of(absolute(candidate));
            }
        }
        return Optional.empty();
    }

    /**
     * {@code candidate}, absolute, and normalised where that names the same file: {@code link/..} after a link to a
     * directory is the link target's parent, not the link's directory, so it is kept as written there (normalising
     * it as text would read another file, or none).
     */
    private static Path absolute(Path candidate) {
        Path absolute = candidate.toAbsolutePath();
        Path normalized = absolute.normalize();
        try {
            if (Files.isSameFile(normalized, absolute)) {
                return normalized;
            }
        } catch (IOException e) {
            // The normalised path names no file: it isn't this one.
        }
        return absolute;
    }

    private static Optional<Path> directoryOf(String id) {
        try {
            return Optional.ofNullable(Path.of(id).getParent());
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<String> read(String file) {
        return read(file, Optional.empty()).map(Library.Source::text);
    }

    @Override
    public Optional<Library.Source> read(String file, Optional<String> importer) {
        Optional<Path> found = resolve(file, importer);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Path path = found.get();
        try {
            return Optional.of(new Library.Source(id(path), Main.decode(Files.readAllBytes(path), path.toString())));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + path + ": " + Main.reason(e), e);
        }
    }

    /** The file's real path, or its absolute normalised path when that can't be had. */
    static String id(Path path) {
        try {
            return path.toRealPath().toString();
        } catch (IOException e) {
            return absolute(path).toString();
        }
    }
}
