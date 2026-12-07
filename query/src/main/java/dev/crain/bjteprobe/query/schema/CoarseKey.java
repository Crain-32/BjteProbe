package dev.crain.bjteprobe.query.schema;

/**
 * A coarse key for one argument of a two-argument {@code Bool} function: a bucket its values fall in, such that the
 * function is FALSE for two values whose buckets differ. A path pattern's bucket is its first literal segment
 * ({@code /admin/**} is {@code admin}), or {@link #ANY} when it starts with a wildcard; a path's is its first segment.
 * A query joining two relations through such a function ({@code where matches(r.pattern, f.path)}) then compares only
 * values of matching buckets, and of {@link #ANY}: the result is the same, with fewer calls (see {@link Fn2#keyed}).
 *
 * @param <A> the argument's values
 */
@FunctionalInterface
public interface CoarseKey<A> {
    /** The bucket of a value that may match a value of any bucket. */
    Object ANY = Any.ANY;

    /** {@code value}'s bucket: any value with equals and hashCode, or {@link #ANY}; null means {@link #ANY}. */
    Object bucket(A value);

    /** The type of {@link #ANY}. */
    enum Any { ANY }
}
