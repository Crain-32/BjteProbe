package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.List;
import java.util.Optional;

/**
 * A variable ranging over the rows of a source: {@code Var<Bean> b = BEAN.as("b")}. Named explicitly, because Java
 * can't see a lambda parameter's name at runtime and the printed text must say what the variable is called.
 */
public final class Var<T> extends Term<T> {
    private final QueryNode.Binding binding;
    private final Optional<Expr> condition;

    private Var(String name, QueryNode.Source source, QType<T> type, List<Def> uses, Optional<Expr> condition) {
        super(new Expr.Name(name), type, uses);
        this.binding = new QueryNode.Binding(name, source);
        this.condition = condition;
    }

    /** A variable named {@code name} over {@code source}, whose rows have type {@code type}. */
    public static <T> Var<T> bind(String name, QueryNode.Source source, QType<T> type, List<Def> uses) {
        return bind(name, source, type, uses, Optional.empty());
    }

    /**
     * As {@link #bind(String, QueryNode.Source, QType, List)}, over the rows of {@code source} that {@code condition}
     * picks: given the variable, the where conjunct that narrows it ({@code s.grammar == "httpSecurity"}), which the
     * query writes first in its where clause. Java narrows a variable where it binds it, so javac knows its rows' type.
     */
    public static <T> Var<T> bind(String name, QueryNode.Source source, QType<T> type, List<Def> uses,
            java.util.function.Function<Expr, Expr> condition) {
        return bind(name, source, type, uses, Optional.of(condition.apply(new Expr.Name(name))));
    }

    private static <T> Var<T> bind(String name, QueryNode.Source source, QType<T> type, List<Def> uses, Optional<Expr> condition) {
        if (!Parser.isName(name)) {
            throw new IllegalArgumentException("'" + name + "' can't be a variable name in a query");
        }
        return new Var<>(name, source, type, uses, condition);
    }

    /** The where conjunct that narrows this variable where it is bound, if any. */
    public Optional<Expr> condition() {
        return condition;
    }

    public String name() {
        return binding.name();
    }

    public QueryNode.Binding binding() {
        return binding;
    }
}
