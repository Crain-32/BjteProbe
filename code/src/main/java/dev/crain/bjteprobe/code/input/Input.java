package dev.crain.bjteprobe.code.input;

import dev.crain.bjteprobe.core.Diagnostic;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;

/**
 * Everything one scan reads, in classpath order: application sources first, then libraries.
 * Close it to release open archives and temporary files.
 */
public interface Input extends AutoCloseable {
    List<ClassSource> sources();

    /** True when the libraries the application runs with were all given, so a missing class is really absent. */
    boolean librariesComplete();

    /** The main attributes of the outer archive's manifest, for an executable jar or war; empty otherwise. */
    Optional<SortedMap<String, String>> launcherManifest();

    /**
     * Problems met while opening the input, such as an unreadable nested jar. A platform detector copies them into the
     * scan's {@link dev.crain.bjteprobe.core.Platform#diagnostics()}; no statement's result includes them, and they
     * make nothing partial.
     */
    List<Diagnostic> diagnostics();

    default List<ClassSource> sources(Origin origin) {
        return sources().stream().filter(source -> source.origin() == origin).toList();
    }

    @Override
    void close();
}
