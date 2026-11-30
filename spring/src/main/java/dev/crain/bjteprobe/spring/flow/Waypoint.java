package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Source;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.tree.Expr;
import dev.crain.bjteprobe.query.tree.QueryNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A flow's waypoint ({@code through e}), or waypoints combined, for {@link Flow#through(Waypoint)}:
 *
 * <pre>
 * Waypoint cache = Waypoint.calls(cachedCalls.call()).as("cache");
 * Waypoint hop = Waypoint.method(SERVICE.method("load")).as("hop");
 * Var&lt;FlowRow&gt; f = Flow.of(order).source(repositoryReads.call()).through(cache.or(hop)).sinkReturn(bodies.call()).as("f");
 * from(f).select(f.get(FlowRow.END), cache.call(), hop.call())
 * </pre>
 *
 * is {@code from (flow ... through cachedCalls() as cache or through A#load(..) as hop ...) f select f.end, cache, hop}.
 * {@link #and} crosses waypoints in order (as adding them to the flow one after another does); {@link #or} crosses at
 * least one of them, and a name whose waypoint the row's route didn't cross is UNKNOWN on that row.
 */
public final class Waypoint {
    private final QueryNode.Waypoints node;
    private final List<Def> uses;

    private Waypoint(QueryNode.Waypoints node, List<Def> uses) {
        this.node = node;
        this.uses = List.copyOf(uses);
    }

    /** A call of a method: {@code through A#x(..)}. */
    public static Waypoint method(Term<MemberRef.Method> method) {
        if (!(method.node() instanceof Expr.MethodRef reference)) {
            throw new IllegalArgumentException("A waypoint is a method reference (TypeRef.method), not " + method.node());
        }
        return leaf(reference, method.uses());
    }

    /** A call of one of the methods a definition lists. */
    public static Waypoint methods(Source<MethodRef> methods) {
        return leaf(invoke(methods), methods.uses());
    }

    /** A call of one of the methods a query selects. */
    public static Waypoint methods(Query<Row1<MethodRef>> methods) {
        return leaf(new QueryNode.Subquery(methods.node()), methods.uses());
    }

    /** One of the call sites a definition lists: {@code through cachedCalls()}. */
    public static Waypoint calls(Source<CallSite> calls) {
        return leaf(invoke(calls), calls.uses());
    }

    /** One of the call sites a query selects. */
    public static Waypoint calls(Query<Row1<CallSite>> calls) {
        return leaf(new QueryNode.Subquery(calls.node()), calls.uses());
    }

    private static Waypoint leaf(QueryNode.Endpoint endpoint, List<Def> uses) {
        return new Waypoint(new QueryNode.Waypoint(endpoint, Optional.empty()), uses);
    }

    private static QueryNode.Endpoint invoke(Source<?> rows) {
        if (!(rows.node() instanceof QueryNode.Invoke invoke)) {
            throw new IllegalArgumentException("A waypoint is a definition's rows (Def.call), not " + rows.node());
        }
        return invoke;
    }

    /** This waypoint, named: {@code through e as name}, a name beside the flow's variable for the call crossed here. */
    public Waypoint as(String name) {
        if (!(node instanceof QueryNode.Waypoint waypoint)) {
            throw new IllegalStateException("Only a single waypoint is named, not waypoints combined");
        }
        if (!Parser.isName(name)) {
            throw new IllegalArgumentException("'" + name + "' can't be a name in a query");
        }
        return new Waypoint(new QueryNode.Waypoint(waypoint.endpoint(), Optional.of(name)), uses);
    }

    /** The call this named waypoint's row crossed: its name, for a where clause or a select. */
    public Term<CallSite> call() {
        if (!(node instanceof QueryNode.Waypoint(QueryNode.Endpoint ignored, Optional<String> name)) || name.isEmpty()) {
            throw new IllegalStateException("Only a named waypoint (as(..)) has a call to select");
        }
        return Term.named(name.get(), CodeTypes.CALL_SITE);
    }

    /** This, then {@code next}: crossed in order, {@code through a and through b} (written {@code through a through b}). */
    public Waypoint and(Waypoint next) {
        return new Waypoint(QueryNode.Waypoints.inOrder(List.of(node, next.node)), joined(next.uses));
    }

    /** This or {@code other}: at least one crossed, {@code through a or through b}; {@link #and} binds tighter in text. */
    public Waypoint or(Waypoint other) {
        return new Waypoint(QueryNode.Waypoints.anyOf(List.of(node, other.node)), joined(other.uses));
    }

    /** The tree text's waypoints parse to. */
    public QueryNode.Waypoints node() {
        return node;
    }

    public List<Def> uses() {
        return uses;
    }

    private List<Def> joined(List<Def> more) {
        List<Def> all = new ArrayList<>(uses);
        more.stream().filter(def -> !all.contains(def)).forEach(all::add);
        return all;
    }
}
