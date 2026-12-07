package dev.crain.bjteprobe.jpa;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.ArrayList;
import java.util.List;

/**
 * What the jpa domain reads: the Persistence API's annotations, javax before JPA 3.0 and jakarta from it; every
 * spelling a candidate, the classpath decides.
 */
public final class JpaVocabulary {
    static final Component PERSISTENCE = new Component("persistence-api");

    /**
     * The annotations of the classes a persistence provider makes and calls back: entities, mapped superclasses,
     * embeddables and converters.
     */
    public static final List<TypeSym> MANAGED = List.of(persistence("Entity"), persistence("MappedSuperclass"), persistence("Embeddable"),
            persistence("Converter"));
    /**
     * The annotations whose class values the provider makes: entity listeners, converters, id classes, and the result
     * classes of result set mappings and named native and stored procedure queries.
     */
    public static final List<TypeSym> CLASS_VALUED = List.of(persistence("EntityListeners"), persistence("Convert"), persistence("Converts"),
            persistence("IdClass"), persistence("SqlResultSetMapping"), persistence("ConstructorResult"), persistence("NamedNativeQuery"),
            persistence("NamedStoredProcedureQuery"));

    private JpaVocabulary() {
    }

    /** Every symbol this class declares. */
    public static List<Symbol> symbols() {
        List<Symbol> all = new ArrayList<>(MANAGED);
        all.addAll(CLASS_VALUED);
        return List.copyOf(all);
    }

    private static TypeSym persistence(String name) {
        return new TypeSym("persistence." + name, List.of(new Candidate("javax.persistence." + name, PERSISTENCE, VersionRange.ALL),
                new Candidate("jakarta.persistence." + name, PERSISTENCE, VersionRange.ALL)));
    }
}
