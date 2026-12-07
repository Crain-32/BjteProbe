package dev.crain.bjteprobe.query.schema;

import java.util.Optional;

/**
 * How {@code orderedBy} orders a type's values when the order between some of them isn't known: the order a framework
 * registers objects in may be the order their class declares them within a class, while across classes it depends on
 * how the classes were found, which the scan doesn't know. A type declares one with {@link EntityType#ordered}.
 *
 * <p>{@code orderedBy} lists rows in {@link #compare}'s order, which is total, so the listing is the same every run.
 * Rows tied on every key before this one, whose values here are {@link #undetermined} between them, are labelled
 * UNKNOWN, with the reason as evidence: where they come in the real order isn't known.
 */
public interface PartialOrder<T> {
    /** The order rows are listed in: negative, zero or positive as {@code left} comes before, with or after {@code right}. */
    int compare(T left, T right);

    /** Why the real order between {@code left} and {@code right} isn't known; empty where {@link #compare} is it. */
    Optional<String> undetermined(T left, T right);
}
