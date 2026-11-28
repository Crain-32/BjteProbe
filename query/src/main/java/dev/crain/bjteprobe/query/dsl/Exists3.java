package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;

/** A definition with three parameters whose body is {@code exists}, as {@link Exists1} has one. Built by {@link Def#exists}. */
public final class Exists3<A, B, C> implements Def {
    private final Def1.Param<A> first;
    private final Def1.Param<B> second;
    private final Def1.Param<C> third;
    private final Defined<FromClause> defined;

    @SuppressWarnings("unchecked")
    private Exists3(String name, Def1.Param<A> first, Def1.Param<B> second, Def1.Param<C> third, Def.Body3<A, B, C, FromClause> body) {
        this.first = first;
        this.second = second;
        this.third = third;
        this.defined = new Defined<>(name, List.of(first, second, third),
                params -> body.apply((Term<A>) params.get(0), (Term<B>) params.get(1), (Term<C>) params.get(2)));
    }

    static <A, B, C> Exists3<A, B, C> of(String name, Def1.Param<A> first, Def1.Param<B> second, Def1.Param<C> third,
            Def.Body3<A, B, C, FromClause> body) {
        return new Exists3<>(name, first, second, third, body);
    }

    /** {@code name(a, b, c)}: TRUE where a row of the body is, as {@code exists} is. */
    public Term<Tri> call(A a, B b, C c) {
        return call(Defined.literal(a, first), Defined.literal(b, second), Defined.literal(c, third));
    }

    public Term<Tri> call(Term<? extends A> a, Term<? extends B> b, Term<? extends C> c) {
        List<Term<?>> args = List.of(a, b, c);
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
