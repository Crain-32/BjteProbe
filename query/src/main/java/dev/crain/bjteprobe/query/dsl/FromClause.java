package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.SequencedSet;

/** {@code from b, c where ...}, waiting for its {@code select}, or for {@link Dsl#exists}. */
public final class FromClause {
    private final List<Var<?>> vars;
    private final Optional<Term<Tri>> where;

    FromClause(List<Var<?>> vars, Optional<Term<Tri>> where) {
        if (vars.isEmpty()) {
            throw new IllegalArgumentException("A query needs at least one variable");
        }
        this.vars = List.copyOf(vars);
        this.where = where;
    }

    /** Adds a condition; a second call joins it to the first with {@code and}. */
    public FromClause where(Term<Tri> condition) {
        return new FromClause(vars, Optional.of(where.map(existing -> existing.and(condition)).orElse(condition)));
    }

    public <A> Query<Row1<A>> select(Term<A> first) {
        return select(List.of(first), values -> new Row1<>(cast(values.get(0))));
    }

    public <A, B> Query<Row2<A, B>> select(Term<A> first, Term<B> second) {
        return select(List.of(first, second), values -> new Row2<>(cast(values.get(0)), cast(values.get(1))));
    }

    public <A, B, C> Query<Row3<A, B, C>> select(Term<A> first, Term<B> second, Term<C> third) {
        return select(List.of(first, second, third), values -> new Row3<>(cast(values.get(0)), cast(values.get(1)), cast(values.get(2))));
    }

    public <A, B, C, D> Query<Row4<A, B, C, D>> select(Term<A> first, Term<B> second, Term<C> third, Term<D> fourth) {
        return select(List.of(first, second, third, fourth), values -> new Row4<>(cast(values.get(0)), cast(values.get(1)), cast(values.get(2)),
                cast(values.get(3))));
    }

    /**
     * A select of any number of columns, each read from a {@link Row} by the term that selected it:
     * {@code row.get(name)}, typed by the term. Javac picks {@link Row1} to {@link Row4} for one to four terms written
     * out, and this for five or more, or for an array of terms.
     */
    public Query<Row> select(Term<?>... columns) {
        if (columns.length == 0) {
            throw new IllegalArgumentException("A select needs at least one column");
        }
        List<Term<?>> terms = List.of(columns);
        List<Expr> nodes = terms.stream().map(Term::node).toList();
        return select(terms, values -> new Row(nodes, values));
    }

    /**
     * The from clause's tree. A variable narrowed where it is bound ({@code TRACE.of(grammar)}) puts its condition first
     * in the where clause, before the query's own conjuncts, all joined by {@code and} as text writes them left to
     * right, so the printed text parses back to this tree.
     */
    QueryNode.From node() {
        List<Expr> conjuncts = new ArrayList<>();
        vars.forEach(var -> var.condition().ifPresent(conjuncts::add));
        if (conjuncts.isEmpty()) {
            return new QueryNode.From(vars.stream().map(Var::binding).toList(), where.map(Term::node));
        }
        where.ifPresent(condition -> conjuncts.addAll(conjuncts(condition.node())));
        Expr all = conjuncts.getFirst();
        for (Expr next : conjuncts.subList(1, conjuncts.size())) {
            all = new Expr.Binary(Expr.Op.AND, all, next);
        }
        return new QueryNode.From(vars.stream().map(Var::binding).toList(), Optional.of(all));
    }

    /** The operands of a chain of {@code and}s, in order. */
    private static List<Expr> conjuncts(Expr condition) {
        if (condition instanceof Expr.Binary binary && binary.op() == Expr.Op.AND) {
            List<Expr> both = new ArrayList<>(conjuncts(binary.left()));
            both.addAll(conjuncts(binary.right()));
            return both;
        }
        return List.of(condition);
    }

    List<Def> uses(List<? extends Term<?>> more) {
        SequencedSet<Def> all = new LinkedHashSet<>();
        vars.forEach(var -> all.addAll(var.uses()));
        where.ifPresent(condition -> all.addAll(condition.uses()));
        more.forEach(term -> all.addAll(term.uses()));
        return new ArrayList<>(all);
    }

    private <R> Query<R> select(List<Term<?>> columns, java.util.function.Function<List<Object>, R> row) {
        List<Expr> nodes = columns.stream().map(Term::node).toList();
        return Query.of(new QueryNode.Select(node(), nodes, List.of()), columns.stream().<dev.crain.bjteprobe.query.schema.QType<?>>map(Term::type).toList(),
                uses(columns), row);
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }
}
