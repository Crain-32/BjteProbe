package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.query.schema.Reads;
import dev.crain.bjteprobe.query.schema.Schema;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * What a statement's plan declares it reads ({@link Reads}): the declarations of every relation it scans, function it
 * calls, attribute and navigation it reads, matcher and flow it uses, in its clauses and in every definition and
 * subquery it calls, through definitions too. Read from the plan, not from what a run happened to evaluate, so the
 * problems a statement shows don't depend on the order its rows came in, on an {@code exists} that stopped at its first
 * match, or on a memo.
 */
final class Uses {
    private final Schema schema;
    private final Set<Reads> reads = new LinkedHashSet<>();
    private final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());

    private Uses(Schema schema) {
        this.schema = schema;
    }

    /** The reads {@code query}'s handles declare, in the order first met. */
    static Set<Reads> of(Schema schema, Plan.Query query) {
        Uses uses = new Uses(schema);
        uses.query(query);
        return uses.reads;
    }

    private void handle(Object handle) {
        reads.addAll(schema.reads(handle));
    }

    private void query(Plan.Query query) {
        if (!seen.add(query)) {
            return;
        }
        query.bindings().forEach(binding -> source(binding.source()));
        query.where().ifPresent(this::value);
        if (query instanceof Plan.Select select) {
            select.groupedBy().forEach(this::value);
            select.columns().forEach(this::value);
            select.orderedBy().forEach(this::order);
            select.spreads().forEach(binding -> source(binding.source()));
        }
    }

    private void order(Plan.Order order) {
        switch (order) {
            case Plan.Key key -> value(key.value());
            case Plan.Merge merge -> {
                order(merge.left());
                order(merge.right());
            }
        }
    }

    private void definition(Plan.Definition definition) {
        query(definition.body());
    }

    private void source(Plan.Source source) {
        switch (source) {
            case Plan.RelationScan scan -> handle(scan.relation());
            case Plan.DefRows call -> {
                call.args().forEach(this::value);
                definition(call.definition());
            }
            case Plan.Nested nested -> query(nested.query());
            case Plan.FlowRows flow -> {
                handle(flow.flow());
                value(flow.subject());
                flow.source().ifPresent(this::endpoint);
                flow.through().forEach(this::endpoint);
                flow.sink().ifPresent(this::endpoint);
            }
            case Plan.Navigate navigate -> {
                handle(navigate.attribute());
                value(navigate.target());
            }
            case Plan.Elements elements -> value(elements.list());
            case Plan.Guarded guarded -> {
                value(guarded.guard());
                source(guarded.source());
            }
            case Plan.Invalid ignored -> {
            }
        }
    }

    private void endpoint(Plan.Endpoint endpoint) {
        switch (endpoint) {
            case Plan.MethodReference reference -> value(reference.method());
            case Plan.MethodRows methods -> source(methods.methods());
            case Plan.ParameterRows parameters -> source(parameters.parameters());
            case Plan.CallRows calls -> source(calls.calls());
        }
    }

    private void value(Plan.Value value) {
        switch (value) {
            case Plan.Get get -> {
                handle(get.attribute());
                value(get.target());
            }
            case Plan.SymbolGet get -> {
                handle(get.matcher());
                get.attributes().forEach(this::handle);
            }
            case Plan.VariantGet get -> {
                handle(get.discriminator());
                get.attributes().values().forEach(this::handle);
            }
            case Plan.Shorthand shorthand -> {
                handle(shorthand.accessor());
                value(shorthand.read());
            }
            case Plan.Call call -> {
                handle(call.function());
                call.args().forEach(this::value);
            }
            case Plan.DefTruth truth -> {
                truth.args().forEach(this::value);
                definition(truth.definition());
            }
            case Plan.Match match -> {
                handle(match.matcher());
                value(match.value());
                value(match.symbol());
            }
            case Plan.Element element -> value(element.list());
            case Plan.Slice slice -> value(slice.list());
            case Plan.Builtin builtin -> builtin.args().forEach(this::value);
            case Plan.OrUnknown call -> value(call.call());
            case Plan.And and -> both(and.left(), and.right());
            case Plan.Or or -> both(or.left(), or.right());
            case Plan.Not not -> value(not.operand());
            case Plan.Equals equals -> both(equals.left(), equals.right());
            case Plan.Less less -> both(less.left(), less.right());
            case Plan.In in -> both(in.value(), in.list());
            case Plan.Literal ignored -> {
            }
            case Plan.Variable ignored -> {
            }
            case Plan.GroupKey ignored -> {
            }
            case Plan.Count ignored -> {
            }
            case Plan.Invalid ignored -> {
            }
        }
    }

    private void both(Plan.Value left, Plan.Value right) {
        value(left);
        value(right);
    }
}
