package dev.crain.bjteprobe.query.text;

import java.util.Map;
import java.util.Optional;

/**
 * Where a document's {@code import def name from "file.query"} reads other query files: the file-resolution context
 * a text definition is imported through. A document checked without one can't import definitions.
 *
 * <p>An import is resolved knowing which file writes it ({@link #read(String, Optional)}), so a library can resolve it
 * relative to that file, and each file read has an id, by which the checker finds an import cycle. A library that
 * implements only {@link #read(String)} resolves every import the same way wherever it is written, and its ids are the
 * names imports write.
 */
@FunctionalInterface
public interface Library {
    /** No files: importing a definition is an error that says so. */
    Library NONE = file -> Optional.empty();

    /** A file read: {@code id} names it uniquely within the library (a resolved path, say), and {@code text} is its text. */
    record Source(String id, String text) {
    }

    /** The text of {@code file} as an import names it, if the library has it. */
    Optional<String> read(String file);

    /**
     * The file an import of {@code file} names when the file whose id is {@code importer} writes it ({@code importer}
     * is empty for the document being checked), if the library has it. The id is the file's name by default.
     */
    default Optional<Source> read(String file, Optional<String> importer) {
        return read(file).map(text -> new Source(file, text));
    }

    /** Files held in memory, by name. */
    static Library of(Map<String, String> files) {
        Map<String, String> copy = Map.copyOf(files);
        return file -> Optional.ofNullable(copy.get(file));
    }
}
