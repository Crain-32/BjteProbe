package dev.crain.bjteprobe.code.input;

import java.util.Optional;
import java.util.SortedSet;

/**
 * One place classes and resources come from: a class directory, a jar, or a part of an executable archive such as
 * {@code BOOT-INF/classes}. Names are paths inside the source with {@code /}; class names are internal names
 * ({@code com/acme/Greeter}).
 */
public interface ClassSource {
    /**
     * A machine-independent name, used in locations: a jar's file name ({@code acme-lib-1.4.2.jar}), or a path
     * inside the archive for a part of one ({@code BOOT-INF/classes}, {@code BOOT-INF/lib/acme-lib-1.4.2.jar}).
     */
    String name();

    Origin origin();

    /** Present for archives. */
    Optional<ArtifactInfo> artifact();

    /** Internal names of the classes in this source, sorted. Multi-release overlays are not listed. */
    SortedSet<String> classNames();

    Optional<byte[]> classBytes(String internalName);

    /** Paths of the non-class files in this source, sorted. */
    SortedSet<String> resources();

    Optional<byte[]> resource(String path);
}
