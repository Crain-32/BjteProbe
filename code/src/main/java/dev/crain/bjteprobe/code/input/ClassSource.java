package dev.crain.bjteprobe.code.input;

import java.util.Optional;
import java.util.SortedSet;

/**
 * One place classes and resources come from: a class directory, a jar, or a part of a Boot archive such as
 * {@code BOOT-INF/classes}. Names are paths inside the source with {@code /}; class names are internal names
 * ({@code fixture/web/GreetingController}).
 */
public interface ClassSource {
    /** A machine-independent name, used in locations: {@code spring-core-5.3.31.jar}, {@code BOOT-INF/classes}. */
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
