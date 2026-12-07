package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.Function;

/**
 * A definition with one parameter that returns rows of {@code T}:
 *
 * <pre>
 * static final Def1&lt;TypeSym, Item&gt; ANNOTATED_WITH = def("annotatedWith", param("a", ANNOTATION), a -&gt; {
 *     Var&lt;Item&gt; i = ITEM.as("i");
 *     return from(i).where(i.get(CLASS).has(a)).select(i);
 * });
 * </pre>
 *
 * {@link Def0}, {@link Def2} and {@link Def3} take none, two and three; {@link Def#exists} makes the ones whose body is
 * {@code exists}.
 */
public final class Def1<A, T> implements Def {
    private final Def1.Param<A> param;
    private final Defined<Query<Row1<T>>> defined;

    /** A parameter: its name, as text will print it, and its type. */
    public record Param<A>(String name, QType<A> type) {
        public Param {
            checkName(name);
        }
    }

    @SuppressWarnings("unchecked")
    private Def1(String name, Param<A> param, Function<Term<A>, Query<Row1<T>>> body) {
        this.param = param;
        this.defined = new Defined<>(name, List.of(param), params -> body.apply((Term<A>) params.get(0)));
    }

    public static <A> Param<A> param(String name, QType<A> type) {
        return new Param<>(name, type);
    }

    public static <A, T> Def1<A, T> def(String name, Param<A> param, Function<Term<A>, Query<Row1<T>>> body) {
        return new Def1<>(name, param, body);
    }

    public Source<T> call(A argument) {
        return call(Defined.literal(argument, param));
    }

    @SuppressWarnings("unchecked")
    public Source<T> call(Term<? extends A> argument) {
        List<Term<?>> args = List.of(argument);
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

    static void checkName(String name) {
        if (!Parser.isName(name)) {
            throw new IllegalArgumentException("'" + name + "' can't be a name in a query");
        }
    }
}
