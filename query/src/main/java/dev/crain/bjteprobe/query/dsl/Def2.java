package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.BiFunction;

/**
 * A definition with two parameters that returns rows of {@code T}, as {@link Def1} has one:
 *
 * <pre>
 * static final Def2&lt;Long, String, Item&gt; SIZED_NOT = Def2.def("sizedNot", param("n", INT), param("s", STRING), (n, s) -&gt; {
 *     Var&lt;Item&gt; i = ITEM.as("i");
 *     return from(i).where(i.get(SIZE).eq(n).and(i.get(NAME).ne(s))).select(i);
 * });
 * </pre>
 *
 * prints {@code def sizedNot(n: Int, s: String) = ...}, and {@code SIZED_NOT.call(2L, "a").as("x")} binds its rows.
 */
public final class Def2<A, B, T> implements Def {
    private final Def1.Param<A> first;
    private final Def1.Param<B> second;
    private final Defined<Query<Row1<T>>> defined;

    @SuppressWarnings("unchecked")
    private Def2(String name, Def1.Param<A> first, Def1.Param<B> second, BiFunction<Term<A>, Term<B>, Query<Row1<T>>> body) {
        this.first = first;
        this.second = second;
        this.defined = new Defined<>(name, List.of(first, second), params -> body.apply((Term<A>) params.get(0), (Term<B>) params.get(1)));
    }

    public static <A, B, T> Def2<A, B, T> def(String name, Def1.Param<A> first, Def1.Param<B> second,
            BiFunction<Term<A>, Term<B>, Query<Row1<T>>> body) {
        return new Def2<>(name, first, second, body);
    }

    public Source<T> call(A a, B b) {
        return call(Defined.literal(a, first), Defined.literal(b, second));
    }

    @SuppressWarnings("unchecked")
    public Source<T> call(Term<? extends A> a, Term<? extends B> b) {
        List<Term<?>> args = List.of(a, b);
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
