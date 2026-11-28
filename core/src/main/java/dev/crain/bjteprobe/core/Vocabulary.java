package dev.crain.bjteprobe.core;

/**
 * Turns version-independent {@link Symbol}s into the names one scanned service uses. Resolution looks at the
 * classpath first, because real classpaths mix versions (Boot 4 with its Jackson 2 module, Boot 2.7 with Security
 * 5.8); versions decide only when the classpath can't.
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
