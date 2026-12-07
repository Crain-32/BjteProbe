package dev.crain.bjteprobe.core;

import java.util.List;

/**
 * A logical name for something a framework or library defines, independent of version: "the library's Widget type",
 * "its Builder's include method", "the file it registers extensions in". Questions and strategies refer to symbols; a
 * {@link Vocabulary} turns them into the spellings that apply to one scanned service.
 */
public sealed interface Symbol permits Symbol.TypeSym, Symbol.MethodSym, Symbol.PropertySym, Symbol.ResourceSym {
    String id();

    List<Candidate> candidates();

    /** A class, interface or annotation; candidates are binary names. */
    record TypeSym(String id, List<Candidate> candidates) implements Symbol {
        public TypeSym {
            candidates = List.copyOf(candidates);
        }
    }

    /**
     * A method of {@code owner} or of one of its supertypes; candidates are {@code name} (any parameters) or
     * {@code name(type, ...)} with binary parameter names, arrays as {@code java.lang.String[]}.
     */
    record MethodSym(String id, TypeSym owner, List<Candidate> candidates) implements Symbol {
        public MethodSym {
            candidates = List.copyOf(candidates);
        }
    }

    /** A configuration property, or a prefix when the candidate ends with {@code .}. */
    record PropertySym(String id, List<Candidate> candidates) implements Symbol {
        public PropertySym {
            candidates = List.copyOf(candidates);
        }
    }

    /**
     * A classpath resource; {@code path#key} names one key of a properties file such as
     * {@code META-INF/acme.properties}.
     */
    record ResourceSym(String id, List<Candidate> candidates) implements Symbol {
        public ResourceSym {
            candidates = List.copyOf(candidates);
        }
    }
}
