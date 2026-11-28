package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.Fn2;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * The {@code spring.web} functions over request denotations: {@code covers}, {@code overlaps} and {@code moreSpecific},
 * each a pure function of its two {@link RequestPattern}s ({@link RequestRelations}), keyed for joins by
 * {@link RequestPattern#bucket} (keys on the handle, the first literal segment or ANY). They read no version: the
 * dialects are on the values. They are not {@code covering} any library's versions, which would stop the keys from
 * being used.
 *
 * <pre>
 * with domain spring {
 *     from trace e, trace t                      // a matcher step has a request
 *     where e.root == t.root and e.index &lt; t.index and covers(e.request, t.request)
 *     select e.method, t.method
 * }
 * </pre>
 */
public final class WebFunctions {
    /** A pattern's coarse key: two patterns of different keys match no request in common. */
    public static final CoarseKey<RequestPattern> KEY = RequestPattern::bucket;

    /** {@code covers(a, b)}: every request {@code b} matches, {@code a} matches too. */
    public static final Fn2<RequestPattern, RequestPattern, Tri> COVERS = Fn2.of("covers", Prim.BOOL, "a", RequestPattern.TYPE, "b",
            RequestPattern.TYPE, (a, b, context) -> given("covers", a, b, RequestRelations::covers)).keyed(KEY, KEY);

    /** {@code overlaps(a, b)}: some request both match. */
    public static final Fn2<RequestPattern, RequestPattern, Tri> OVERLAPS = Fn2.of("overlaps", Prim.BOOL, "a", RequestPattern.TYPE, "b",
            RequestPattern.TYPE, (a, b, context) -> given("overlaps", a, b, RequestRelations::overlaps)).keyed(KEY, KEY);

    /**
     * {@code moreSpecific(a, b)}: for a request both match, Spring prefers {@code a}'s pattern, by the dialect's
     * comparator; FALSE where no request matches both, which is what lets it be keyed.
     */
    public static final Fn2<RequestPattern, RequestPattern, Tri> MORE_SPECIFIC = Fn2.of("moreSpecific", Prim.BOOL, "a", RequestPattern.TYPE,
            "b", RequestPattern.TYPE, (a, b, context) -> given("moreSpecific", a, b, RequestRelations::moreSpecific)).keyed(KEY, KEY);

    private WebFunctions() {
    }

    /**
     * The relation, where both arguments have a value; otherwise UNKNOWN, saying which has none: a trace step that
     * isn't a matcher step ({@code Access}, {@code Authorize}) has no {@code request}, and
     * {@code covers(b.request, a.request)} on one is "covers: its second argument has no value" rather than a failure
     * of the whole statement. The argument's own fact, which says why it has none, is joined to the answer by the
     * evaluator.
     */
    private static Fact<Tri> given(String name, RequestPattern a, RequestPattern b,
            java.util.function.BiFunction<RequestPattern, RequestPattern, Fact<Tri>> relation) {
        if (a != null && b != null) {
            return relation.apply(a, b);
        }
        Fact<Tri> unknown = Fact.of(Tri.UNKNOWN);
        if (a == null) {
            unknown = unknown.because(new Evidence(name + ": its first argument has no value", Location.NOWHERE));
        }
        if (b == null) {
            unknown = unknown.because(new Evidence(name + ": its second argument has no value", Location.NOWHERE));
        }
        return unknown;
    }
}
