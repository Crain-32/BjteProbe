package dev.crain.bjteprobe.code.input;

import java.util.SortedMap;
import java.util.SortedSet;

/**
 * The types application code refers to, read from its class files: constant pool classes, and types in member
 * descriptors and signatures. A type the application was compiled against existed on its compile classpath, which
 * says something about library versions even when no library was given.
 */
public interface TypeReferences {
    /** Binary names ({@code java.net.http.HttpClient}) referenced by application classes, sorted. */
    SortedSet<String> referencedTypes();

    /** For each referenced type, the application classes that reference it (binary names), sorted. */
    SortedMap<String, SortedSet<String>> referencingClasses();
}
