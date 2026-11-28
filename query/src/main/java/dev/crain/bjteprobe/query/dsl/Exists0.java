package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.Supplier;

/**
 * A definition with no parameters whose body is {@code exists}: {@code def anyBig() = exists item i where big(i)}, a
 * {@code Bool} a where clause calls ({@code where anyBig()}). Built by {@link Def#exists(String, Supplier)}.
 */
public final class Exists0 implements Def {
    private final Defined<FromClause> defined;

    private Exists0(String name, Supplier<FromClause> body) {
        this.defined = new Defined<>(name, List.of(), params -> body.get());
    }

    static Exists0 of(String name, Supplier<FromClause> body) {
        return new Exists0(name, body);
    }

    /** {@code name()}: TRUE where a row of the body is, as {@code exists} is. */
    public Term<Tri> call() {
        return new Term<>(new Expr.Call(Defined.written(this), List.of()), Prim.BOOL, List.of(this));
    }

    @Override
    public String name() {
        return defined.name();
    }

    @Override
    public Statement.Definition definition() {
        return defined.definition(new QueryNode.Exists(defined.body().node(), List.of()));
    }

    @Override
    public List<Def> uses() {
        return defined.body().uses(List.of());
    }
}
