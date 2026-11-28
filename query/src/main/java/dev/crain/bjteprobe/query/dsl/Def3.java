package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;

/**
 * A definition with three parameters that returns rows of {@code T}, as {@link Def1} has one: {@code Def3.def(name,
 * param(..), param(..), param(..), (a, b, c) -> query)}.
 */
public final class Def3<A, B, C, T> implements Def {
    private final Def1.Param<A> first;
    private final Def1.Param<B> second;
    private final Def1.Param<C> third;
    private final Defined<Query<Row1<T>>> defined;

    @SuppressWarnings("unchecked")
    private Def3(String name, Def1.Param<A> first, Def1.Param<B> second, Def1.Param<C> third, Def.Body3<A, B, C, Query<Row1<T>>> body) {
        this.first = first;
        this.second = second;
        this.third = third;
        this.defined = new Defined<>(name, List.of(first, second, third),
                params -> body.apply((Term<A>) params.get(0), (Term<B>) params.get(1), (Term<C>) params.get(2)));
    }

    public static <A, B, C, T> Def3<A, B, C, T> def(String name, Def1.Param<A> first, Def1.Param<B> second, Def1.Param<C> third,
            Def.Body3<A, B, C, Query<Row1<T>>> body) {
        return new Def3<>(name, first, second, third, body);
    }

    public Source<T> call(A a, B b, C c) {
        return call(Defined.literal(a, first), Defined.literal(b, second), Defined.literal(c, third));
    }

    @SuppressWarnings("unchecked")
    public Source<T> call(Term<? extends A> a, Term<? extends B> b, Term<? extends C> c) {
        List<Term<?>> args = List.of(a, b, c);
        return new Source<>(new QueryNode.Invoke(Defined.written(this), Defined.nodes(args)), (QType<T>) defined.body().columns().getFirst(),
                Defined.uses(args, this));
    }

    @Override
    public String name() {
        return defined.name();
    }

    @Override
    public Statement.Definition definition() {
        return defined.definition(defined.body().node());
    }

    @Override
    public List<Def> uses() {
        return defined.body().uses();
    }
}
