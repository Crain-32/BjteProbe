package dev.crain.bjteprobe.core;

import java.util.Collections;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * The spellings of a symbol that apply to one scanned service, and how the vocabulary knows.
 *
 * @param names candidate names; binary type names for types, the candidate text for methods, properties, resources
 */
public record Resolved(Symbol symbol, SortedSet<String> names, How how, List<Diagnostic> diagnostics) {
    /** How the vocabulary arrived at {@code names}. */
    public enum How {
        /** Found on the classpath (or referenced by application code that compiled against it). */
        PRESENT,
        /** Not there: the classpath is complete and has none of the candidates, or every candidate's range excludes the version. */
        ABSENT,
        /** Chosen from the detected versions, because the classpath can't say (or, for properties and resources, never can). */
        PREDICTED,
        /** Versions unknown: every candidate that might apply. */
        ALL_CANDIDATES
    }

    public Resolved {
        names = Collections.unmodifiableSortedSet(new TreeSet<>(names));
        diagnostics = List.copyOf(diagnostics);
    }

    public boolean matches(String name) {
        return names.contains(name);
    }

    public boolean isEmpty() {
        return names.isEmpty();
    }

    public String render() {
        return symbol.id() + " " + how + " " + names;
    }
}
