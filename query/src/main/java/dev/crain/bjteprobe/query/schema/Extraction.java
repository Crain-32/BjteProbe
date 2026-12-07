package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Platform;
import java.util.List;
import java.util.Set;

/** What a fact strategy works with while it runs. */
public interface Extraction extends FactAccess {
    /** The platform the strategy was gated with: the scan's, narrowed by any version the statement assumes. */
    Platform platform();

    /**
     * Another relation's rows, in the same version context. Reading rows that are partial (or a relation that is
     * being extracted, which is a cycle) makes this strategy's rows partial too. Facts computed from these rows
     * should carry their labels ({@link Fact#and}).
     */
    @Override
    <T> List<Fact<T>> rows(RelationDef<T> relation);

    /** Adds a row to one of the relations the strategy {@link FactStrategy#produces produces}. */
    <T> void add(RelationDef<T> relation, Fact<T> fact);

    void diagnose(Diagnostic diagnostic);

    /**
     * A diagnostic about one partition of {@code relation}, which this strategy produces and which is {@link
     * RelationDef#partitioned partitioned}: why rows whose partition key is {@code key} may be missing (a trace chain's
     * {@code TRACE_HANDED}). A statement shows it only where a read of {@code relation} may keep that partition's rows
     * by the attributes the partitions {@link RelationDef#sharing share}: a read narrowed to other grammars
     * ({@code s.grammar == "httpSecurity"}) doesn't show an {@code httpClient} chain's problems, since a statement
     * shows only the problems of the grammars it reads. Elsewhere, and in every other relation the strategy produces,
     * it is a diagnostic as {@link #diagnose(Diagnostic)} gives.
     */
    default <T> void diagnose(RelationDef<T> relation, Object key, Diagnostic diagnostic) {
        diagnose(diagnostic);
    }

    /** Marks this strategy's rows as possibly incomplete; a diagnostic should say why. */
    void partial();

    /**
     * Marks one partition of {@code relation}, which this strategy produces and which is
     * {@link RelationDef#partitioned partitioned}, as possibly incomplete: rows whose partition key is {@code key} may be
     * missing (a trace chain where a value was dropped). A read restricted to another partition stays complete; a
     * diagnostic should say why.
     */
    <T> void partial(RelationDef<T> relation, Object key);

    /**
     * Marks one partition of {@code relation} as possibly incomplete, as {@link #partial(RelationDef, Object)} does, but
     * only in rows whose {@link RelationDef#scopedBy scope} attribute has none of {@code complete}'s values: the rows
     * with those values are all there (a trace chain that read past a call that can't set its request matcher has every
     * {@code SecurityMatcher} step). A partition marked both ways is partial in the rows neither excludes; marked by
     * {@link #partial(RelationDef, Object)}, in every row. A diagnostic should say why.
     */
    <T> void partial(RelationDef<T> relation, Object key, Set<?> complete);
}
