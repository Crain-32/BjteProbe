package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.tree.Expr;
import java.util.List;

/**
 * {@code list*}, built by {@link Dsl#spread}: a term of the list's element type, which as a select's column or key gives
 * a row per element, and a source a variable can range over: {@code Var<String> t = spread(tags).as("t")}.
 */
public final class Spread<E> extends Term<E> {
    Spread(Term<List<E>> list, QType<E> element) {
        super(new Expr.Spread(list.node()), element, list.uses());
    }

    /** A variable over the elements: {@code from mark m, m.tags* t}. */
    public Var<E> as(String name) {
        return Var.bind(name, (Expr.Spread) node(), type(), uses());
    }
}
