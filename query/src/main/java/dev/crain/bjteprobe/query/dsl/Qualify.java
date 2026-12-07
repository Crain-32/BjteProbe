package dev.crain.bjteprobe.query.dsl;

import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.Node;
import dev.crain.bjteprobe.query.tree.QueryNode;
import dev.crain.bjteprobe.query.tree.Statement;
import java.util.List;
import java.util.Map;

/**
 * Rewrites a Java DSL document's tree for the verbose print: every relation, function and definition a domain
 * registers is written qualified by its area ({@code items.item}, {@code items.active(i)}), as text would write it.
 * What can't be qualified in text stays as it is: {@code has}, a navigation ({@code m.tags}), {@code flow}, an
 * assumption, a setting's word.
 */
final class Qualify {
    private final Map<Node, Domain> names;
    private final Schema schema;

    private Qualify(Map<Node, Domain> names, Schema schema) {
        this.names = names;
        this.schema = schema;
    }

    /** {@code statement} with each name {@code names} resolves written qualified. */
    static Statement statement(Statement statement, Map<Node, Domain> names, Schema schema) {
        return new Qualify(names, schema).statement(statement);
    }

    private Statement statement(Statement statement) {
        return switch (statement) {
            case Statement.Definition definition -> new Statement.Definition(definition.name(), definition.params(), query(definition.body()));
            case Statement.Run run -> new Statement.Run(query(run.query()));
            case Statement.With with -> new Statement.With(with.settings(), with.body().stream().map(this::statement).toList());
            case Statement.Assumptions assumptions -> assumptions;
        };
    }

    /**
     * {@code matches} in {@code acme.paths} as {@code paths.matches}: its area's shortest qualifier among the others
     * with that name.
     */
    private String qualified(String written, Node at) {
        Domain domain = names.get(at);
        if (domain == null) {
            return written;
        }
        String name = written.substring(written.lastIndexOf('.') + 1);
        List<Domain> others = schema.registrations(name).stream().flatMap(entry -> entry.domain().stream()).toList();
        return domain.qualifier(others) + "." + name;
    }

    private QueryNode query(QueryNode query) {
        return switch (query) {
            case QueryNode.Select select -> new QueryNode.Select(from(select.from()), exprs(select.columns()), exprs(select.groupedBy()),
                    exprs(select.orderedBy()), select.assuming());
            case QueryNode.Exists exists -> new QueryNode.Exists(from(exists.from()), exists.assuming());
            case QueryNode.Flow flow -> new QueryNode.Flow(expr(flow.subject()), flow.source().map(this::endpoint),
                    flow.through().map(through -> through.map(this::endpoint)), flow.sink().map(this::endpoint), flow.param(), flow.returns(), flow.assuming());
        };
    }

    private QueryNode.From from(QueryNode.From from) {
        return new QueryNode.From(from.bindings().stream().map(binding -> new QueryNode.Binding(binding.name(), source(binding.source()))).toList(),
                from.where().map(this::expr));
    }

    private QueryNode.Source source(QueryNode.Source source) {
        return switch (source) {
            case QueryNode.Relation relation -> names.containsKey(relation) ? dev.crain.bjteprobe.query.schema.RelationDef.Sources
                    .of(qualified(relation.name(), relation)) : relation;
            case QueryNode.Invoke invoke -> invoke(invoke);
            case QueryNode.Subquery subquery -> new QueryNode.Subquery(query(subquery.query()));
            case QueryNode.Navigate navigate -> navigate;
            case Expr.Spread spread -> new Expr.Spread(expr(spread.target()));
        };
    }

    private QueryNode.Endpoint endpoint(QueryNode.Endpoint endpoint) {
        return switch (endpoint) {
            case Expr.MethodRef method -> method;
            case QueryNode.Invoke invoke -> invoke(invoke);
            case QueryNode.Subquery subquery -> new QueryNode.Subquery(query(subquery.query()));
        };
    }

    private QueryNode.Invoke invoke(QueryNode.Invoke invoke) {
        return new QueryNode.Invoke(qualified(invoke.function(), invoke), exprs(invoke.args()));
    }

    private List<Expr> exprs(List<Expr> exprs) {
        return exprs.stream().map(this::expr).toList();
    }

    private Expr expr(Expr expr) {
        return switch (expr) {
            case Expr.Get get -> new Expr.Get(expr(get.target()), get.attribute());
            case Expr.Qualified qualified -> new Expr.Qualified(expr(qualified.target()), qualified.annotation(), qualified.attribute());
            case Expr.GrammarQualified qualified -> new Expr.GrammarQualified(expr(qualified.target()), qualified.grammar(), qualified.attribute());
            case Expr.Call call -> call(call);
            case Expr.OrUnknown call -> new Expr.OrUnknown(call(call.call()));
            case Expr.Binary binary -> new Expr.Binary(binary.op(), expr(binary.left()), expr(binary.right()));
            case Expr.Not not -> new Expr.Not(expr(not.operand()));
            case Expr.Index index -> new Expr.Index(expr(index.target()), index.selector());
            case Expr.Spread spread -> new Expr.Spread(expr(spread.target()));
            case Expr.Merge merge -> new Expr.Merge(expr(merge.left()), expr(merge.right()));
            default -> expr;
        };
    }

    private Expr.Call call(Expr.Call call) {
        return new Expr.Call(qualified(call.function(), call), exprs(call.args()));
    }
}
