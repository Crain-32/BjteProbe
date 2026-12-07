package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Applicability;
import java.util.List;
import java.util.function.Consumer;

/**
 * One way of extracting facts, for the versions where it applies: the "how" that changes when a library does. Every
 * strategy registered for a relation whose applicability isn't FALSE runs, and their rows are combined:
 *
 * <ul>
 *   <li>TRUE: the strategy runs and its facts stand as they are.</li>
 *   <li>UNKNOWN (the platform can't tell): it runs anyway, and each fact becomes UNKNOWN, assuming the requirements
 *       the platform couldn't decide. Strategies for different versions then give "true under A" and "true under
 *       B" instead of a merged answer.</li>
 *   <li>FALSE: it doesn't run.</li>
 * </ul>
 *
 * A strategy may produce several relations from one pass (one model of a program's objects may give the objects,
 * their dependencies and their conditions); it runs once per scan and version context, however many of them are
 * read. When the "how" changes in a release, add a strategy whose applicability starts there and end the old one's;
 * don't edit the old one.
 *
 * <p>A strategy that is its relations' <b>body</b> for some versions of a library says so ({@link #covers}; built with
 * {@link #body}). A relation whose strategies cover a library has no body on a scan that has the library at a version
 * none of them covers: it has no rows from them there, so its rows are incomplete, and say why with a {@code NO_BODY}
 * diagnostic naming the relation, the library and the version. A scan without the library needs no body: no rows, and
 * complete.
 */
public interface FactStrategy {
    /** Unique and stable; results say which strategies produced them. */
    String id();

    Applicability applicability();

    /** The relations {@link #extract} adds rows to. */
    List<RelationDef<?>> produces();

    /** Adds rows through {@link Extraction#add}. Problems in the scanned code become diagnostics, never exceptions. */
    void extract(Extraction extraction);

    /**
     * The settings whose value changes what this strategy extracts, such as {@code scope}, which decides which
     * classes the code relations list. Its rows are kept once per value of these, and a statement that reads them
     * says which values it read them under. Most strategies depend on none.
     */
    default List<SettingDef<?>> settings() {
        return List.of();
    }

    /**
     * The versions of a library this strategy is the body for, which together with its relation's other strategies'
     * say which versions the relation has rows for at all: {@code acme-lib [5.3,)}. Its applicability should
     * hold only there; {@link #body} declares both from one range. Empty (the default) for a strategy that adds rows
     * wherever it applies, and is no version's body.
     */
    default List<Applicability.InRange> covers() {
        return List.of();
    }

    /**
     * A strategy that is its relations' body for {@code versions} of a library: it applies there ({@link #applicability}
     * is that range), and {@link #covers} it.
     */
    static FactStrategy body(String id, Applicability.InRange versions, List<RelationDef<?>> produces, Consumer<Extraction> extract) {
        return of(id, new Applicability(List.of(versions)), produces, List.of(), List.of(versions), extract);
    }

    /** A strategy from its parts, for strategies too small for a class of their own. */
    static FactStrategy of(String id, Applicability applicability, List<RelationDef<?>> produces, Consumer<Extraction> extract) {
        return of(id, applicability, produces, List.of(), extract);
    }

    /** As {@link #of(String, Applicability, List, Consumer)}, for a strategy that depends on {@code settings}. */
    static FactStrategy of(String id, Applicability applicability, List<RelationDef<?>> produces, List<SettingDef<?>> settings,
            Consumer<Extraction> extract) {
        return of(id, applicability, produces, settings, List.of(), extract);
    }

    private static FactStrategy of(String id, Applicability applicability, List<RelationDef<?>> produces, List<SettingDef<?>> settings,
            List<Applicability.InRange> covers, Consumer<Extraction> extract) {
        List<RelationDef<?>> relations = List.copyOf(produces);
        List<SettingDef<?>> depends = List.copyOf(settings);
        List<Applicability.InRange> covered = List.copyOf(covers);
        return new FactStrategy() {
            @Override
            public List<Applicability.InRange> covers() {
                return covered;
            }

            @Override
            public List<SettingDef<?>> settings() {
                return depends;
            }

            @Override
            public String id() {
                return id;
            }

            @Override
            public Applicability applicability() {
                return applicability;
            }

            @Override
            public List<RelationDef<?>> produces() {
                return relations;
            }

            @Override
            public void extract(Extraction extraction) {
                extract.accept(extraction);
            }

            @Override
            public String toString() {
                return id;
            }
        };
    }
}
