package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * What every Java definition shares ({@link Def0} to {@link Def3}, {@link Exists0} to {@link Exists3}): a name, typed
 * parameters, and a body built from the parameters' terms when first needed, so a domain's provider can register the
 * definition before the schema its handles consult exists.
 *
 * @param <B> the body: a one-column {@link Query}, or the {@link FromClause} an {@code exists} takes
 */
final class Defined<B> {
    private final String name;
    private final List<Def1.Param<?>> params;
    private final Function<List<Term<?>>, B> build;
    private B body;

    Defined(String name, List<Def1.Param<?>> params, Function<List<Term<?>>, B> build) {
        Def1.checkName(name);
        this.name = name;
        this.params = List.copyOf(params);
        this.build = build;
    }

    String name() {
        return name;
    }

    synchronized B body() {
        if (body == null) {
            body = build.apply(params.stream().<Term<?>>map(Defined::term).toList());
        }
        return body;
    }

    private static <A> Term<A> term(Def1.Param<A> param) {
        return new Term<>(new Expr.Name(param.name()), param.type(), List.of());
    }

    /** The parameters as text writes them: {@code n: Int}. */
    List<Statement.Param> written() {
        return params.stream().map(param -> new Statement.Param(param.name(), param.type().name())).toList();
    }

    /** {@code def name(params) = body}. */
    Statement.Definition definition(QueryNode body) {
        return new Statement.Definition(name, written(), body);
    }

    /** {@code argument} as a term of {@code param}'s type: a literal. */
    static <A> Term<A> literal(A argument, Def1.Param<A> param) {
        return Term.literal(argument, param.type());
    }

    /** A call's arguments, as trees. */
    static List<Expr> nodes(List<? extends Term<?>> args) {
        return args.stream().<Expr>map(Term::node).toList();
    }

    /** What a call of {@code self} uses: the definitions its arguments call, then {@code self}. */
    static List<Def> uses(List<? extends Term<?>> args, Def self) {
        List<Def> uses = new ArrayList<>(Term.usesOf(args));
        uses.add(self);
        return uses;
    }

    /** The name a call writes: qualified only where two domains register it. */
    static String written(Def self) {
        return Schema.installed().written(self);
    }
}
