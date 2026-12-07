package dev.crain.bjteprobe.core;

/**
 * Turns version-independent {@link Symbol}s into the names one scanned service uses. Resolution looks at the
 * classpath first, because real classpaths mix versions (a framework's 4.x with a module for 2.x of a library it
 * also ships 3.x of); versions decide only when the classpath can't.
 */
public interface Vocabulary {
    Resolved resolve(Symbol symbol);

    /** Whether any spelling of the symbol is there. */
    default Tri present(Symbol symbol) {
        Resolved resolved = resolve(symbol);
        return switch (resolved.how()) {
            case PRESENT -> Tri.of(!resolved.isEmpty());
            case ABSENT -> Tri.FALSE;
            case PREDICTED, ALL_CANDIDATES -> resolved.isEmpty() ? Tri.FALSE : Tri.UNKNOWN;
        };
    }
}
