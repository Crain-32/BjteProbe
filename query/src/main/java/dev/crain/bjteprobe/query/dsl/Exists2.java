package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.BiFunction;

/** A definition with two parameters whose body is {@code exists}, as {@link Exists1} has one. Built by {@link Def#exists}. */
public final class Exists2<A, B> implements Def {
    private final Def1.Param<A> first;
    private final Def1.Param<B> second;
    private final Defined<FromClause> defined;

    @SuppressWarnings("unchecked")
    private Exists2(String name, Def1.Param<A> first, Def1.Param<B> second, BiFunction<Term<A>, Term<B>, FromClause> body) {
        this.first = first;
        this.second = second;
        this.defined = new Defined<>(name, List.of(first, second), params -> body.apply((Term<A>) params.get(0), (Term<B>) params.get(1)));
    }

    static <A, B> Exists2<A, B> of(String name, Def1.Param<A> first, Def1.Param<B> second, BiFunction<Term<A>, Term<B>, FromClause> body) {
        return new Exists2<>(name, first, second, body);
    }

    /** {@code name(a, b)}: TRUE where a row of the body is, as {@code exists} is. */
    public Term<Tri> call(A a, B b) {
        return call(Defined.literal(a, first), Defined.literal(b, second));
    }

    public Term<Tri> call(Term<? extends A> a, Term<? extends B> b) {
        List<Term<?>> args = List.of(a, b);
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
