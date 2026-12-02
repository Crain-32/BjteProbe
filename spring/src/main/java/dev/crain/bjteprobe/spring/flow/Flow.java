package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Source;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@code flow} in the Java DSL, building the tree the text does:
 *
 * <pre>
 * Flow.of(TypeRef.named("com.acme.Order").field("total")).source(REPOSITORY_METHODS.call()).sink(client.method("send")).rows(scan)
 * </pre>
 *
 * A source alone, a sink alone, or both; a sink's parameter can be pinned, or the sink be its methods' returns
 * ({@link #sinkReturn}); a source may be parameters ({@link #sourceParameters}), and so may a sink
 * ({@link #sinkParameters}):
 *
 * <pre>
 * Flow.of(STRING).sourceParameters(requestParams).sink(JDBC_TEMPLATE.method("queryForList"), 0)
 * Flow.of(order.field("total")).source(repository.method("findAll")).sinkReturn(bodyWriters)
 * Flow.of(order).source(repositoryReads.call()).throughCalls(cachedCalls.call()).sinkReturn(bodies.call())
 * </pre>
 *
 * Waypoints ({@link #through}, {@link #throughCalls}) lie between the source and the sink, crossed in the order they
 * are added; each row's {@link FlowRow#legs} are its route cut at them. A {@link Waypoint} may be named, its call
 * selected beside the flow's variable, and waypoints combined with {@link Waypoint#and} and {@link Waypoint#or}.
 *
 * <p> Like any query, it keeps the
 * {@link dev.crain.bjteprobe.query.dsl.Settings} in force when {@link #query()} builds it ({@code flowDepth}).
 */
public final class Flow {
    private final Expr subject;
    private final Optional<QueryNode.Endpoint> source;
    private final Optional<QueryNode.Waypoints> through;
    private final Optional<QueryNode.Endpoint> sink;
    private final Optional<Long> param;
    private final boolean returns;
    private final List<Def> uses;

    private Flow(Expr subject, Optional<QueryNode.Waypoints> through, Optional<QueryNode.Endpoint> source, Optional<QueryNode.Endpoint> sink,
            Optional<Long> param, List<Def> uses) {
        this(subject, through, source, sink, param, false, uses);
    }

    private Flow(Expr subject, Optional<QueryNode.Waypoints> through, Optional<QueryNode.Endpoint> source, Optional<QueryNode.Endpoint> sink,
            Optional<Long> param, boolean returns, List<Def> uses) {
        this.subject = subject;
        this.through = through;
        this.source = source;
        this.sink = sink;
        this.param = param;
        this.returns = returns;
        this.uses = List.copyOf(uses);
    }

    /** A flow of one field: {@code Flow.of(TypeRef.named("com.acme.Order").field("total"))}. */
    public static Flow of(Term<MemberRef.Field> field) {
        return new Flow(field.node(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), field.uses());
    }

    /** A flow of every field of a class. */
    public static Flow of(TypeRef type) {
        return new Flow(type.term().node(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), List.of());
    }

    /** Out of a method's return: {@code A#x(..)}. */
    public Flow source(Term<MemberRef.Method> method) {
        return new Flow(subject, through, Optional.of(reference(method)), sink, param, returns, joined(method.uses()));
    }

    /** Out of the returns of the methods a definition lists. */
    public Flow source(Source<MethodRef> methods) {
        return new Flow(subject, through, Optional.of(invoke(methods)), sink, param, returns, joined(methods.uses()));
    }

    /** Out of the returns of the methods a query selects. */
    public Flow source(Query<Row1<MethodRef>> methods) {
        return new Flow(subject, through, Optional.of(new QueryNode.Subquery(methods.node())), sink, param, returns, joined(methods.uses()));
    }

    /**
     * Out of the parameters a query selects: values entering their methods,
     * {@code source (from handler h, h.method.parameters p where ... select p)}.
     */
    public Flow sourceParameters(Query<Row1<Parameter>> parameters) {
        return new Flow(subject, through, Optional.of(new QueryNode.Subquery(parameters.node())), sink, param, returns, joined(parameters.uses()));
    }

    /** Out of the parameters a definition lists. */
    public Flow sourceParameters(Source<Parameter> parameters) {
        return new Flow(subject, through, Optional.of(invoke(parameters)), sink, param, returns, joined(parameters.uses()));
    }

    /**
     * Into the parameters a query selects, as calls' arguments: {@code sink (from handler h, h.method.parameters p where
     * ... select p)}.
     */
    public Flow sinkParameters(Query<Row1<Parameter>> parameters) {
        return new Flow(subject, through, source, Optional.of(new QueryNode.Subquery(parameters.node())), Optional.empty(), joined(parameters.uses()));
    }

    /** Into the parameters a definition lists, as calls' arguments. */
    public Flow sinkParameters(Source<Parameter> parameters) {
        return new Flow(subject, through, source, Optional.of(invoke(parameters)), Optional.empty(), joined(parameters.uses()));
    }

    /** Into a method's return: {@code sink C#y(..) return}. */
    public Flow sinkReturn(Term<MemberRef.Method> method) {
        return new Flow(subject, through, source, Optional.of(reference(method)), Optional.empty(), true, joined(method.uses()));
    }

    /** Into the returns of the methods a definition lists. */
    public Flow sinkReturn(Source<MethodRef> methods) {
        return new Flow(subject, through, source, Optional.of(invoke(methods)), Optional.empty(), true, joined(methods.uses()));
    }

    /** Into the returns of the methods a query selects: {@code sink (from handler h where writesBody(h) select h.method) return}. */
    public Flow sinkReturn(Query<Row1<MethodRef>> methods) {
        return new Flow(subject, through, source, Optional.of(new QueryNode.Subquery(methods.node())), Optional.empty(), true, joined(methods.uses()));
    }

    /**
     * Through a call of a method, a waypoint between the source and the sink: {@code through A#x(..)}. Several waypoints
     * are crossed in the order they are added.
     */
    public Flow through(Term<MemberRef.Method> method) {
        return through(Waypoint.method(method));
    }

    /** Through a call of one of the methods a definition lists. */
    public Flow through(Source<MethodRef> methods) {
        return through(Waypoint.methods(methods));
    }

    /** Through a call of one of the methods a query selects. */
    public Flow through(Query<Row1<MethodRef>> methods) {
        return through(Waypoint.methods(methods));
    }

    /**
     * Through one of the call sites a query selects: {@code through (from method m, m.calls c, advice(c)* a where
     * a.family == "CACHE" select c)}.
     */
    public Flow throughCalls(Query<Row1<CallSite>> calls) {
        return through(Waypoint.calls(calls));
    }

    /** Through one of the call sites a definition lists: {@code through cachedCalls()}. */
    public Flow throughCalls(Source<CallSite> calls) {
        return through(Waypoint.calls(calls));
    }

    /**
     * Through waypoints, after any already added: named ({@link Waypoint#as}) or combined ({@link Waypoint#and},
     * {@link Waypoint#or}).
     */
    public Flow through(Waypoint waypoints) {
        Optional<QueryNode.Waypoints> all = Optional.of(through.map(known -> QueryNode.Waypoints.inOrder(List.of(known, waypoints.node())))
                .orElse(waypoints.node()));
        return new Flow(subject, all, source, sink, param, returns, joined(waypoints.uses()));
    }

    /** Into any parameter of a method: {@code C#y(..)}. */
    public Flow sink(Term<MemberRef.Method> method) {
        return new Flow(subject, through, source, Optional.of(reference(method)), Optional.empty(), joined(method.uses()));
    }

    /** Into parameter {@code param} of a method. */
    public Flow sink(Term<MemberRef.Method> method, int param) {
        return sink(method).param(param);
    }

    public Flow sink(Source<MethodRef> methods) {
        return new Flow(subject, through, source, Optional.of(invoke(methods)), Optional.empty(), joined(methods.uses()));
    }

    public Flow sink(Source<MethodRef> methods, int param) {
        return sink(methods).param(param);
    }

    public Flow sink(Query<Row1<MethodRef>> methods) {
        return new Flow(subject, through, source, Optional.of(new QueryNode.Subquery(methods.node())), Optional.empty(), joined(methods.uses()));
    }

    public Flow sink(Query<Row1<MethodRef>> methods, int param) {
        return sink(methods).param(param);
    }

    private Flow param(int index) {
        if (index < 0) {
            throw new IllegalArgumentException("A parameter index is 0 or more, not " + index);
        }
        return new Flow(subject, through, source, sink, Optional.of((long) index), uses);
    }

    /** The tree a text {@code flow} statement parses to. */
    public QueryNode.Flow node() {
        if (source.isEmpty() && sink.isEmpty()) {
            throw new IllegalStateException("A flow needs a source, a sink, or both");
        }
        return new QueryNode.Flow(subject, source, through, sink, param, returns, List.of());
    }

    /** The flow as a query, its rows typed; built now, so it keeps the settings in force. */
    public Query<FlowRow> query() {
        return Query.of(node(), List.of(FlowRow.TYPE), uses, values -> (FlowRow) values.getFirst());
    }

    /** A variable over the flow's rows, for {@code from(f)}: {@code from (flow ...) f}. */
    public Var<FlowRow> as(String name) {
        return Var.bind(name, new QueryNode.Subquery(node()), FlowRow.TYPE, uses);
    }

    public List<Fact<FlowRow>> rows(Scan scan) {
        return query().rows(scan);
    }

    public Result evaluate(Scan scan) {
        return query().evaluate(scan);
    }

    public String toText() {
        return query().toText();
    }

    private static QueryNode.Endpoint reference(Term<MemberRef.Method> method) {
        if (!(method.node() instanceof Expr.MethodRef reference)) {
            throw new IllegalArgumentException("A flow's endpoint is a method reference (TypeRef.method), not " + method.node());
        }
        return reference;
    }

    private static QueryNode.Endpoint invoke(Source<?> methods) {
        if (!(methods.node() instanceof QueryNode.Invoke invoke)) {
            throw new IllegalArgumentException("A flow's endpoint is a definition's rows (Def.call), not " + methods.node());
        }
        return invoke;
    }

    private List<Def> joined(List<Def> more) {
        List<Def> all = new ArrayList<>(uses);
        more.stream().filter(def -> !all.contains(def)).forEach(all::add);
        return all;
    }
}
