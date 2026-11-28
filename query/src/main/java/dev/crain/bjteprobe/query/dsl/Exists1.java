package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.Function;

/**
 * A definition with one parameter whose body is {@code exists}: its answer is a {@code Bool}, so a where clause calls it
 * ({@code where not hasField(t)}), as text calls {@code def hasField(t: Type) = exists field f where f.owner == t}.
 * Built by {@link Def#exists}; its body is built when first needed, as {@link Def1}'s is.
 */
public final class Exists1<A> implements Def {
    private final Def1.Param<A> param;
    private final Defined<FromClause> defined;

    @SuppressWarnings("unchecked")
    private Exists1(String name, Def1.Param<A> param, Function<Term<A>, FromClause> body) {
        this.param = param;
        this.defined = new Defined<>(name, List.of(param), params -> body.apply((Term<A>) params.get(0)));
    }

    static <A> Exists1<A> of(String name, Def1.Param<A> param, Function<Term<A>, FromClause> body) {
        return new Exists1<>(name, param, body);
    }

    /** {@code name(argument)}: TRUE where a row of the body is, as {@code exists} is. */
    public Term<Tri> call(A argument) {
        return call(Defined.literal(argument, param));
    }

    public Term<Tri> call(Term<? extends A> argument) {
        List<Term<?>> args = List.of(argument);
        return new Term<>(new Expr.Call(Defined.written(this), Defined.nodes(args)), Prim.BOOL, Defined.uses(args, this));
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
