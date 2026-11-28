package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A definition written with the Java DSL. It has the same shape as a text {@code def}, and a query that calls it
 * carries it into its document, so the document prints and runs on its own. One that returns rows takes none to three
 * parameters ({@link Def0} to {@link Def3}); one whose body is {@code exists} too ({@link Exists0} to {@link Exists3},
 * from {@link #exists}).
 */
public sealed interface Def permits Def0, Def1, Def2, Def3, Exists0, Exists1, Exists2, Exists3 {
    String name();

    Statement.Definition definition();

    /** The definitions its body calls. */
    List<Def> uses();

    /** A definition's body built from three parameters' terms, as a {@link BiFunction} is from two. */
    @FunctionalInterface
    interface Body3<A, B, C, R> {
        R apply(Term<A> a, Term<B> b, Term<C> c);
    }

    /**
     * A definition with one parameter whose body is {@code exists}, called as a {@code Bool}:
     *
     * <pre>
     * static final Exists1&lt;TypeName&gt; HAS_FIELD = Def.exists("hasField", param("t", CodeTypes.TYPE), t -&gt; {
     *     Var&lt;FieldRef&gt; f = CodeFacts.FIELD.as("f");
     *     return from(f).where(f.get(CodeTypes.FIELD_OWNER).eq(t));
     * });
     * </pre>
     *
     * prints {@code def hasField(t: Type) = exists field f where f.owner == t}, and {@code HAS_FIELD.call(t).not()}
     * is {@code not hasField(t)}. The body is the from clause {@code exists} would take.
     */
    static <A> Exists1<A> exists(String name, Def1.Param<A> param, Function<Term<A>, FromClause> body) {
        return Exists1.of(name, param, body);
    }

    /** As {@link #exists(String, Def1.Param, Function)}, with no parameters: {@code def anyBig() = exists ...}. */
    static Exists0 exists(String name, Supplier<FromClause> body) {
        return Exists0.of(name, body);
    }

    /** As {@link #exists(String, Def1.Param, Function)}, with two parameters. */
    static <A, B> Exists2<A, B> exists(String name, Def1.Param<A> first, Def1.Param<B> second, BiFunction<Term<A>, Term<B>, FromClause> body) {
        return Exists2.of(name, first, second, body);
    }

    /** As {@link #exists(String, Def1.Param, Function)}, with three parameters. */
    static <A, B, C> Exists3<A, B, C> exists(String name, Def1.Param<A> first, Def1.Param<B> second, Def1.Param<C> third,
            Body3<A, B, C, FromClause> body) {
        return Exists3.of(name, first, second, third, body);
    }
}
