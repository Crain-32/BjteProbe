package dev.crain.bjteprobe.query.schema;

import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import java.util.List;
import java.util.function.Supplier;

/**
 * Reading facts: what a strategy ({@link Extraction}) and a function ({@link FunctionContext}) share, so helpers
 * such as a scan's merged annotations serve both.
 */
public interface FactAccess {
    Scan scan();

    /** A relation's rows, in the current version context and under the current settings. */
    <T> List<Fact<T>> rows(RelationDef<T> relation);

    /**
     * The rows of {@code relation}'s partitions whose rows have {@code value} of {@code by}, an attribute they share: a
     * read of those partitions only, which the reader declares ({@link Reads}). A raw {@link #rows} of a
     * relation whose partitions share attributes reads every partition.
     */
    default <T> List<Fact<T>> rows(RelationDef<T> relation, Attr<T, ?> by, Object value) {
        reads(relation, by, value);
        List<Fact<T>> all = ReadCheck.narrowed(relation, () -> rows(relation));
        return all.stream().filter(row -> java.util.Objects.equals(by.get(row.value(), this), value)).toList();
    }

    /**
     * Says the caller reads the partitions of {@code relation} whose rows have {@code value} of {@code by} by other means
     * than its rows (the chains of one format, computed again from the scan). A reader declares what it reads
     * ({@link Reads}); the test build checks it ({@link ReadCheck}). Elsewhere it does nothing.
     */
    default void reads(RelationDef<?> relation, Attr<?, ?> by, Object value) {
        ReadCheck.read(relation, by, value);
    }

    /**
     * A value computed once per scan and version context, shared by strategies and functions, such as the scan's
     * merged annotations. {@code key} should be a constant owned by the caller (with any setting the value depends
     * on), and the value must not hold the scan.
     */
    <T> T memo(Object key, Supplier<T> compute);

    /**
     * A setting's value here: for a function, the running statement's (its default when no {@code with} sets it), and
     * the result then says it was computed under it; for a strategy, the value its rows are kept under, which it
     * must declare in {@link FactStrategy#settings()}.
     */
    <V> V setting(SettingDef<V> setting);

    /**
     * The assumptions an attribute or function is read under: for a function, and for an attribute a statement reads,
     * the running statement's ({@code assuming}, and every {@code with} configuration in force), so an attribute can
     * read them as a function does (a step's {@code pattern} that depends on an assumed flag); none for a strategy,
     * whose rows never rest on a statement's assumptions. An attribute that reads them must key any memo of the scan's
     * ({@link #memo}) by them.
     */
    default List<Assumption> assumptions() {
        return List.of();
    }
}
