package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.tree.Expr;
import java.util.List;

/**
 * What {@link Query#orderedBy} takes: a {@link Term}, keys merged with {@code and} ({@link Ordering}), or keys chained
 * with {@code then} ({@link Ordering.Chain}).
 */
public sealed interface OrderKey permits Term, Ordering, Ordering.Chain {
    /** The keys as the select's {@code orderedBy} list holds them: this one, or each of a chain. */
    List<Expr> keys();

    /** The definitions the keys call. */
    List<Def> uses();

    /**
     * {@code this then next}, which is {@code this, next}: the rows ordered by this key, the ties among them and the rows
     * it has no value for by {@code next}.
     */
    default Ordering.Chain then(OrderKey next) {
        return Ordering.Chain.of(this, next);
    }
}
