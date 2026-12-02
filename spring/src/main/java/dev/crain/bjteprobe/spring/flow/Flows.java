package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.code.calls.Chop;
import dev.crain.bjteprobe.code.calls.Components;
import dev.crain.bjteprobe.codequery.CodeUses;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.code.calls.Edges;
import dev.crain.bjteprobe.codequery.CallGraphs;
import dev.crain.bjteprobe.codequery.CodeMatchers;
import dev.crain.bjteprobe.codequery.CodeSchema;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FlowDef;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.Rows;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * What {@code flow} means for a Spring application: {@link FlowSearch} over the application's methods, with calls
 * resolved knowing the scan's beans and answered by summaries computed one recursion cycle at a time, leaves first;
 * a value is followed up through its callers by substitution, round a recursion cycle as far as it changes. Objects of one allocation site are read {@code flowDepth} deep on a path. Endpoints
 * are matched as {@code m == A#x(..)} matches: a method of that name and parameters on the type or a subtype; the
 * subject as {@code f == B#foo}.
 *
 * <p>The search is kept per scan and version context, source and chop (the methods it analyses): a source's application methods aren't summarised, so their results stay visible as values. It doesn't
 * depend on {@code flowDepth}, which bounds only the walk each statement makes over it.
 */
public final class Flows {
    public static final FlowDef<FlowRow> FLOW = FlowDef.of(FlowRow.TYPE, CodeTypes.METHOD, Flows::evaluate).withParameters(CodeTypes.PARAMETER)
            .withCalls(CodeTypes.CALL_SITE).withWaypoints(FlowRow.WAYPOINTS);

    /** What a search is kept under: its depth and the application methods it leaves unsummarised. */
    private record SearchKey(Set<MethodRef> opaque, Optional<FlowDef.Endpoint> tracked, List<Assumption> assumptions, LiveCode live,
            Set<MethodRef> top) {
    }

    /** What the summaries a search reads are kept under: as a search, but for the methods it analyses. */
    private record SummariesKey(Set<MethodRef> opaque, Optional<FlowDef.Endpoint> tracked, List<Assumption> assumptions, LiveCode live) {
    }

    /** Memo keys of a flow's chop sides: kept per scan, endpoints and dispatch, so a flow asked again reads them once. */
    private static final Object SIDES = new Object();
    private static final Object WAYPOINT_SIDE = new Object();

    private Flows() {
    }

    /**
     * A memo key for a chop side of {@code endpoints}: what matching them reads (the statement's assumptions, which a
     * version-dependent reference resolves under) and the call graph's own key ({@link CallGraphs#key}).
     */
    private static List<Object> sideKey(Object kind, FunctionContext context, Object... endpoints) {
        List<Object> key = new ArrayList<>();
        key.add(kind);
        key.addAll(java.util.Arrays.asList(endpoints));
        key.add(List.copyOf(context.assumptions()));
        key.addAll(CallGraphs.key(context));
        return List.copyOf(key);
    }

    private static Rows<FlowRow> evaluate(FlowDef.Request request, FunctionContext context) {
        int flowDepth = (int) Math.min(context.setting(CodeSchema.FLOW_DEPTH), Integer.MAX_VALUE);
        Optional<CodeIndex> found = context.scan().facet(CodeIndex.class);
        if (found.isEmpty()) {
            return new Rows<>(List.of(), Completeness.PARTIAL,
                    List.of(Diagnostic.warning("NO_CODE_INDEX", "The scan has no code index, so it has no flows", Location.NOWHERE)), List.of());
        }
        CodeIndex index = found.get();
        List<MethodRef> methods = applicationMethods(index);
        Map<MethodRef, Fact<?>> listed = new HashMap<>();
        Map<Parameter, Fact<?>> entering = new HashMap<>();
        Optional<FlowSearch.Parameters> parameters = request.source().filter(FlowDef.Parameters.class::isInstance)
                .map(endpoint -> parameters((FlowDef.Parameters) endpoint, entering));
        Optional<FlowSearch.Endpoint> source = request.source().filter(endpoint -> !(endpoint instanceof FlowDef.Parameters))
                .map(endpoint -> endpoint(endpoint, context, listed, index));
        // A sink of parameters: values reaching them as calls' arguments.
        Map<Parameter, Fact<?>> reaching = new HashMap<>();
        Optional<FlowSearch.SinkParameters> sinkParameters = request.sink().filter(FlowDef.Parameters.class::isInstance)
                .map(endpoint -> sinkParameters((FlowDef.Parameters) endpoint, reaching, index));
        Optional<FlowSearch.Endpoint> sink = request.sink().filter(endpoint -> !(endpoint instanceof FlowDef.Parameters))
                .map(endpoint -> endpoint(endpoint, context, listed, index));
        // A source's methods aren't summarised, so their results stay visible; parameters need nothing of the kind.
        Set<MethodRef> opaque = new TreeSet<>();
        source.ifPresent(endpoint -> methods.stream().filter(method -> endpoint.matches(method) != Tri.FALSE).forEach(opaque::add));
        // Only the methods between the ends are analysed as the top level (the chop, on the call graph flow's calls are
        // narrowed from); a callee outside it is still summarised where a call needs it.
        boolean applicationSink = request.sink().filter(endpoint -> applicationOnly(endpoint, index, context)).isPresent();
        Sides sides = context.memo(sideKey(SIDES, context, request.source(), request.sink(), request.returns(), applicationSink),
                () -> sides(context, index, source, parameters, sink, sinkParameters, request.returns(), applicationSink));
        // Each waypoint: what it holds, and the side of the chop a value crossing it may be on.
        List<Waypoint> waypoints = new ArrayList<>();
        for (FlowDef.Endpoint through : request.through()) {
            waypoints.add(waypoint(through, context, index));
        }
        Edges edges = CallGraphs.edges(context, index);
        List<Set<MethodRef>> waypointSides = new ArrayList<>();
        for (int i = 0; i < waypoints.size(); i++) {
            Waypoint waypoint = waypoints.get(i);
            waypointSides.add(context.memo(sideKey(WAYPOINT_SIDE, context, request.through().get(i)),
                    () -> Collections.unmodifiableSet(Chop.forward(edges, waypoint.in(edges)))));
        }
        // Where a value crossing the waypoints as they combine may be: none where no call could be crossed as they say.
        Optional<Set<MethodRef>> waypointSide = side(request.shape(), waypointSides);
        if (sides.source().isPresent() && sides.source().get().isEmpty() || waypointSide.filter(Set::isEmpty).isPresent()) {
            // Nothing a source's value can reach, or no call a value could cross at the waypoints: no flow, and nothing that
            // could hide one.
            return new Rows<>(List.of(), Completeness.COMPLETE, List.of(), List.of());
        }
        FlowSearch search = search(context, index, methods, opaque, sides.source().orElse(null), request.source().filter(endpoint -> source.isPresent()),
                source.orElse(null));
        Optional<Set<MethodRef>> ends = sides.sink().map(sinkSide -> sides.source().map(sourceSide -> Chop.between(sinkSide, sourceSide))
                .orElse(sinkSide));
        if (waypointSide.isPresent()) {
            Set<MethodRef> side = waypointSide.get();
            ends = Optional.of(ends.map(known -> Chop.between(known, side)).orElse(side));
        }
        if (ends.isPresent()) {
            search = search.within(ends.get());
        }
        FlowSearch.Subject subject = subject(request.subject(), index, context);
        FlowSearch.Result result;
        if (sinkParameters.isPresent()) {
            result = search.toSink(subject, sinkParameters.get(), source, parameters, flowDepth);
        } else if (sink.isPresent() && request.returns()) {
            result = search.toReturn(subject, sink.get(), source, parameters, flowDepth);
        } else if (sink.isPresent()) {
            result = parameters.isPresent() ? search.toSink(subject, sink.get(), request.param(), parameters.get(), flowDepth)
                    : search.toSink(subject, sink.get(), request.param(), source, flowDepth);
        } else {
            result = parameters.isPresent() ? search.fromParameters(subject, parameters.get(), flowDepth)
                    : search.fromSource(subject, source.orElseThrow(), flowDepth);
        }
        List<Fact<FlowRow>> facts = new ArrayList<>();
        Components components = null;
        for (FlowSearch.Hit hit : result.hits()) {
            List<CallSite> route = hit.route().stream().map(crossing -> callSite(crossing, context)).toList();
            Optional<Legs> legs = legs(hit.route(), waypoints, request.shape());
            if (legs.isEmpty()) {
                // The route doesn't cross the waypoints as they say: not a flow this statement asks about.
                continue;
            }
            List<CallSite> crossed = new ArrayList<>();
            for (int i = 0; i < waypoints.size(); i++) {
                Integer at = legs.get().crossed().get(i);
                crossed.add(at == null ? null : route.get(at));
            }
            FlowRow row = new FlowRow(hit.start(), hit.end(), hit.param(), hit.at(), hit.kind().name(), hit.field(), hit.site(), hit.via(),
                    hit.origin(), route, legs.get().legs().stream().map(leg -> leg.stream().map(route::get).toList()).toList(), crossed);
            String what = hit.field() == null ? "the value" : hit.field().owner().simpleName() + "." + hit.field().name();
            Fact<FlowRow> fact = Fact.of(row).withTruth(hit.truth()).because(new Evidence(what + " read from " + hit.origin() + " in "
                    + hit.via().owner().simpleName() + "#" + CodeTypes.name(hit.via()), hit.site()));
            for (Fact<?> label : legs.get().labels()) {
                fact = fact.and(label);
            }
            // A route going through methods that call each other is read going round once: it says which.
            Set<MethodRef> cycle = new TreeSet<>(hit.cycle());
            if (!hit.route().isEmpty()) {
                if (components == null) {
                    components = CallGraphs.components(context, index);
                }
                for (FlowSearch.Crossing crossing : hit.route()) {
                    for (MethodRef method : List.of(crossing.site().method(), crossing.runs())) {
                        components.cycle(method).ifPresent(cycle::addAll);
                    }
                }
            }
            if (!cycle.isEmpty()) {
                fact = fact.because(Evidence.recursive(cycle.stream().map(method -> method.owner().simpleName() + "#" + CodeTypes.name(method))
                        .collect(java.util.stream.Collectors.joining(" ↔ ")), "the route goes through methods that call each other, and is read "
                        + "going round them once", hit.site()));
            }
            for (FlowSearch.Note note : hit.notes()) {
                fact = fact.because(new Evidence(note.text(), note.at()));
            }
            Fact<?> reached = hit.param() < 0 ? null : listedFor(reaching, hit.end(), method -> new Parameter(method, hit.param()), index);
            if (reached != null) {
                fact = fact.and(reached);
            }
            for (MethodRef end : List.of(hit.start(), hit.end())) {
                Fact<?> label = listedFor(listed, end, method -> method, index);
                if (label != null) {
                    fact = fact.and(label);
                }
            }
            if (parameters.isPresent()) {
                // The parameters of start the value entered by: each one's label, the first that settled it.
                // The start method's listed parameters' labels, in index order, a TRUE one first (the hit's own truth
                // already carries the entering parameter's).
                Fact<?> label = entering.entrySet().stream().filter(entry -> entry.getKey().method().equals(hit.start()))
                        .sorted(java.util.Comparator.comparing((Map.Entry<Parameter, Fact<?>> entry) -> entry.getValue().truth() == Tri.TRUE ? 0 : 1)
                                .thenComparingInt(entry -> entry.getKey().index()))
                        .map(Map.Entry::getValue).findFirst().orElse(null);
                if (label != null) {
                    fact = fact.and(label);
                }
            }
            facts.add(fact);
        }
        List<Diagnostic> problems = new ArrayList<>(result.gaps());
        if (result.timedOut()) {
            problems.add(Diagnostic.warning("TIMEOUT", "flow stopped at the statement's timeout: these are the routes found before it, shortest "
                    + "first; longer ones weren't followed", Location.NOWHERE));
        }
        return new Rows<>(facts, result.complete() && !result.timedOut() ? Completeness.COMPLETE : Completeness.PARTIAL, problems, List.of());
    }

    /**
     * A waypoint ({@code through}): the calls a value may cross there, each with the label of the row that listed it.
     * A method (a reference, or methods a definition or subquery lists) is crossed by a call that runs it; a call site
     * (one a definition or subquery lists) by that call.
     */
    private record Waypoint(java.util.function.Function<FlowSearch.Crossing, Fact<?>> crossed, java.util.function.Predicate<MethodRef> runs,
            Set<MethodRef> calling) {
        /** The methods a value crossing this waypoint is in: those whose code makes such a call. */
        Set<MethodRef> in(Edges edges) {
            Set<MethodRef> found = new TreeSet<>(calling);
            found.addAll(edges.calling(runs));
            return found;
        }
    }

    private static Waypoint waypoint(FlowDef.Endpoint endpoint, FunctionContext context, CodeIndex index) {
        return switch (endpoint) {
            case FlowDef.Ref ref -> {
                java.util.function.Predicate<MethodRef> runs = method -> CodeMatchers.METHOD.match(method, ref.method(), Matcher.Reach.BRANCH, context)
                        .value() != Tri.FALSE;
                yield new Waypoint(crossing -> {
                    Tri truth = CodeMatchers.METHOD.match(crossing.runs(), ref.method(), Matcher.Reach.BRANCH, context).value();
                    return truth == Tri.FALSE ? null : Fact.of(null).withTruth(truth);
                }, runs, Set.of());
            }
            case FlowDef.Methods listed -> {
                Map<MethodRef, Fact<?>> labels = new HashMap<>();
                listed.methods().forEach(fact -> labels.merge((MethodRef) fact.value(), fact.withValue(null), Flows::surer));
                yield new Waypoint(crossing -> listedFor(labels, crossing.runs(), method -> method, index),
                        method -> listedFor(labels, method, each -> each, index) != null, Set.of());
            }
            case FlowDef.Calls listed -> {
                Map<List<Object>, Fact<?>> labels = new HashMap<>();
                Set<MethodRef> calling = new TreeSet<>();
                for (Fact<?> fact : listed.calls()) {
                    CallSite call = (CallSite) fact.value();
                    labels.merge(List.of(call.method(), offset(call.location())), fact.withValue(null), Flows::surer);
                    calling.add(call.method());
                }
                yield new Waypoint(crossing -> labels.get(List.of(crossing.site().method(), crossing.site().bci())), method -> false, calling);
            }
            case FlowDef.Parameters ignored -> throw new IllegalArgumentException("A waypoint is methods or call sites, not parameters");
        };
    }

    /** Of two labels for one waypoint, the surer. */
    private static Fact<?> surer(Fact<?> known, Fact<?> other) {
        return known.truth() != Tri.TRUE && other.truth() == Tri.TRUE ? other : known;
    }

    private static int offset(Location location) {
        return location instanceof Location.InCode code ? code.offset() : -1;
    }

    /**
     * A route cut at its waypoints: each leg's indexes into the route, where each waypoint was crossed (by its index in
     * the request; absent for an alternative not taken), and the labels of the waypoints crossed.
     */
    private record Legs(List<List<Integer>> legs, Map<Integer, Integer> crossed, List<Fact<?>> labels) {
    }

    /**
     * Waypoints matched on a route from some position: where each was crossed, the position the next waypoint is looked
     * for from, and their labels.
     */
    private record Match(Map<Integer, Integer> crossed, int next, List<Fact<?>> labels) {
    }

    /**
     * The route's legs, or none where it doesn't cross the waypoints as {@code shape} says. The calls where waypoints
     * were crossed cut the route, in route order: the call reaching one closes its leg, the last leg runs to the route's
     * end, and two waypoints crossed at the same call leave an empty leg between them.
     */
    private static Optional<Legs> legs(List<FlowSearch.Crossing> route, List<Waypoint> waypoints, FlowDef.Shape shape) {
        Optional<Match> match = match(shape, route, waypoints, 0);
        if (match.isEmpty()) {
            return Optional.empty();
        }
        List<List<Integer>> legs = new ArrayList<>();
        int from = 0;
        for (int at : match.get().crossed().values().stream().sorted().toList()) {
            List<Integer> leg = new ArrayList<>();
            for (int i = from; i <= at; i++) {
                leg.add(i);
            }
            legs.add(leg);
            from = at + 1;
        }
        List<Integer> rest = new ArrayList<>();
        for (int i = from; i < route.size(); i++) {
            rest.add(i);
        }
        legs.add(rest);
        return Optional.of(new Legs(legs, match.get().crossed(), match.get().labels()));
    }

    /**
     * {@code shape} matched on the route from position {@code from}, greedily. A waypoint is crossed at the first call
     * from there that crosses it; waypoints in order each from where the one before was crossed (the same call may cross
     * two); alternatives each from {@code from}, every one crossed counting, with the next waypoint looked for from the
     * earliest of them and the surest one's labels the row's.
     */
    private static Optional<Match> match(FlowDef.Shape shape, List<FlowSearch.Crossing> route, List<Waypoint> waypoints, int from) {
        return switch (shape) {
            case FlowDef.Leaf leaf -> {
                Waypoint waypoint = waypoints.get(leaf.index());
                for (int at = from; at < route.size(); at++) {
                    Fact<?> label = waypoint.crossed().apply(route.get(at));
                    if (label != null) {
                        yield Optional.of(new Match(Map.of(leaf.index(), at), at, List.of(label)));
                    }
                }
                yield Optional.empty();
            }
            case FlowDef.InOrder inOrder -> {
                Map<Integer, Integer> crossed = new HashMap<>();
                List<Fact<?>> labels = new ArrayList<>();
                int next = from;
                for (FlowDef.Shape part : inOrder.parts()) {
                    Optional<Match> matched = match(part, route, waypoints, next);
                    if (matched.isEmpty()) {
                        yield Optional.empty();
                    }
                    crossed.putAll(matched.get().crossed());
                    labels.addAll(matched.get().labels());
                    next = matched.get().next();
                }
                yield Optional.of(new Match(crossed, next, labels));
            }
            case FlowDef.AnyOf anyOf -> {
                List<Match> taken = anyOf.parts().stream().flatMap(part -> match(part, route, waypoints, from).stream()).toList();
                if (taken.isEmpty()) {
                    yield Optional.empty();
                }
                Map<Integer, Integer> crossed = new HashMap<>();
                taken.forEach(matched -> crossed.putAll(matched.crossed()));
                int next = taken.stream().mapToInt(Match::next).min().orElseThrow();
                List<Fact<?>> surest = taken.stream().map(Match::labels)
                        .max(java.util.Comparator.comparingInt(labels -> sureness(labels.stream().map(Fact::truth).reduce(Tri.TRUE, Tri::and))))
                        .orElseThrow();
                yield Optional.of(new Match(crossed, next, surest));
            }
        };
    }

    private static int sureness(Tri truth) {
        return switch (truth) {
            case TRUE -> 2;
            case UNKNOWN -> 1;
            case FALSE -> 0;
        };
    }

    /**
     * Where a value crossing waypoints combined as {@code shape} may be, from each waypoint's side: on every side of
     * waypoints in order, on some side of alternatives; none for no waypoints (anywhere).
     */
    private static Optional<Set<MethodRef>> side(FlowDef.Shape shape, List<Set<MethodRef>> sides) {
        return switch (shape) {
            case FlowDef.Leaf leaf -> Optional.of(sides.get(leaf.index()));
            case FlowDef.InOrder inOrder -> {
                Optional<Set<MethodRef>> all = Optional.empty();
                for (FlowDef.Shape part : inOrder.parts()) {
                    Set<MethodRef> side = side(part, sides).orElseThrow();
                    all = Optional.of(all.map(known -> Chop.between(known, side)).orElse(side));
                }
                yield all;
            }
            case FlowDef.AnyOf anyOf -> {
                Set<MethodRef> any = new TreeSet<>();
                anyOf.parts().forEach(part -> any.addAll(side(part, sides).orElseThrow()));
                yield Optional.of(any);
            }
        };
    }

    /** The code built-in's call site a route crossed: the call in its method at that place. */
    private static CallSite callSite(FlowSearch.Crossing crossing, FunctionContext context) {
        Site site = crossing.site();
        for (CallSite call : CodeUses.of(site.method(), context).calls()) {
            if (offset(call.location()) == site.bci()) {
                return call;
            }
        }
        // A call the code built-in doesn't list at that place (a call the IR makes of a normalised form): the method run
        // there, named as a call.
        return new CallSite(site.method(), -1, CallSite.CallKind.VIRTUAL, crossing.runs(), CallSite.Receiver.LOCAL, Optional.empty(), -1,
                Location.code(site.method().owner().binaryName(), site.method().key().render(), site.line(), site.bci()));
    }

    /**
     * A flow's chop ({@link Chop}), on the call graph under the statement's domains: the source side (forward from the
     * methods calling a source, or entered by a source parameter, and every caller above them), empty for no source;
     * and the sink side (backward from the methods calling a sink, or for {@code return} the sink's own), empty where
     * a sink may be a library's method, which library code nothing follows may call unseen.
     */
    private record Sides(Optional<Set<MethodRef>> source, Optional<Set<MethodRef>> sink) {
    }

    /**
     * Where a flow's value may be. The source side is what a sourced search analyses as the top level; ends (a sink's
     * calls and returns) are looked for only in both sides, and calls nothing follows in the whole source side (every
     * method without one), so the answer is the one a search over every method gives.
     */
    private static Sides sides(FunctionContext context, CodeIndex index, Optional<FlowSearch.Endpoint> source,
            Optional<FlowSearch.Parameters> parameters, Optional<FlowSearch.Endpoint> sink, Optional<FlowSearch.SinkParameters> sinkParameters,
            boolean returns, boolean applicationSink) {
        Edges edges = CallGraphs.edges(context, index);
        Optional<Set<MethodRef>> sourceSide = Optional.empty();
        if (source.isPresent()) {
            sourceSide = Optional.of(Collections.unmodifiableSet(Chop.forward(edges, edges.calling(method -> source.get().matches(method) != Tri.FALSE))));
        } else if (parameters.isPresent()) {
            Set<MethodRef> entered = new TreeSet<>();
            for (MethodRef method : edges.methods()) {
                int count = dev.crain.bjteprobe.code.JvmType.parameters(method.descriptor()).size();
                for (int i = 0; i < count; i++) {
                    if (parameters.get().matches(method, i) != Tri.FALSE) {
                        entered.add(method);
                        break;
                    }
                }
            }
            sourceSide = Optional.of(Collections.unmodifiableSet(Chop.forward(edges, entered)));
        }
        Optional<Set<MethodRef>> sinkSide = Optional.empty();
        if (applicationSink && (sink.isPresent() || sinkParameters.isPresent())) {
            java.util.function.Predicate<MethodRef> sinks = sinkParameters.<java.util.function.Predicate<MethodRef>>map(
                    listed -> method -> listed.method(method) != Tri.FALSE).orElseGet(() -> method -> sink.get().matches(method) != Tri.FALSE);
            Set<MethodRef> starts = new TreeSet<>(edges.calling(sinks));
            if (returns) {
                edges.methods().stream().filter(sinks).forEach(starts::add);
            }
            sinkSide = Optional.of(Collections.unmodifiableSet(Chop.backward(edges, starts)));
        }
        return new Sides(sourceSide, sinkSide);
    }

    /** Whether every method an endpoint may be is an application class's (so library code can't call it unseen). */
    private static boolean applicationOnly(FlowDef.Endpoint endpoint, CodeIndex index, FunctionContext context) {
        List<TypeName> owners = switch (endpoint) {
            case FlowDef.Ref ref -> ref.method().owner() instanceof TypeSym symbol
                    ? context.scan().vocabulary().resolve(symbol).names().stream().map(TypeName::of).toList() : List.of();
            case FlowDef.Methods listed -> listed.methods().stream().map(fact -> ((MethodRef) fact.value()).owner()).toList();
            case FlowDef.Parameters listed -> listed.parameters().stream().map(fact -> ((Parameter) fact.value()).method().owner()).toList();
            case FlowDef.Calls ignored -> List.of();
        };
        return !owners.isEmpty() && owners.stream().allMatch(owner -> index.origin(owner) == Origin.APPLICATION);
    }

    /**
     * The search with no source, every application method summarised: the one a sink-only flow uses, and whose call-site
     * index {@code targets(c)}, {@code proxied(c)} and {@code advice(c)} read. Built once per scan, version context and
     * assumptions, on the first use.
     */
    static FlowSearch search(FunctionContext context) {
        CodeIndex index = context.scan().require(CodeIndex.class);
        return search(context, index, null, Set.of());
    }

    /** @param methods the application's methods, or null to list them only if the search isn't built yet */
    private static FlowSearch search(FunctionContext context, CodeIndex index, List<MethodRef> methods, Set<MethodRef> opaque) {
        return search(context, index, methods, opaque, null, Optional.empty(), null);
    }

    /**
     * @param top the methods analysed as the top level (a chop), or null for every application method: the search
     *            {@code targets(c)}'s call-site index reads
     */
    private static FlowSearch search(FunctionContext context, CodeIndex index, List<MethodRef> methods, Set<MethodRef> opaque,
            Set<MethodRef> top, Optional<FlowDef.Endpoint> tracked, FlowSearch.Endpoint tracking) {
        // Keyed by the statement's assumptions too: the bean resolution reads them (profiles decide which beans count).
        // And by ignoreDeadCode: a hand-made object counts only in code an entry point reaches, which depends on the
        // domains in scope (LiveCode's contributors).
        LiveCode live = LiveCode.of(context);
        List<Assumption> assumptions = List.copyOf(context.assumptions());
        Set<MethodRef> analysed = top == null ? null : Set.copyOf(top);
        return context.memo(new SearchKey(opaque, tracked, assumptions, live, analysed), () -> {
            // The summaries are kept apart from the search, so searches over different chops with the same source share them.
            Summaries summaries = context.memo(new SummariesKey(opaque, tracked, assumptions, live), () -> {
                Summaries.Options options = Summaries.Options.DEFAULTS
                        .summarizing(method -> index.origin(method.owner()) == Origin.APPLICATION && !opaque.contains(method))
                        // A source may be one of the methods a call may run: such a call stays a value naming the
                        // call, whichever others it may run, so FlowSearch finds the source among its targets. Without it,
                        // feed.read() (FeedA#read or FeedB#read) with source FeedA#read is FeedB#read's summary alone.
                        .keepingCallsOf(opaque::contains);
                if (tracking != null) {
                    // A source's results record the calls they are returned across: each row's route.
                    Map<MethodRef, Boolean> sources = new java.util.concurrent.ConcurrentHashMap<>();
                    options = options.tracking(method -> sources.computeIfAbsent(method, key -> tracking.matches(key) != Tri.FALSE));
                }
                // A call's dispatch is targets(c)'s answer for it, under this statement's assumptions and ignoreDeadCode,
                // as the memo's key says; flow has no resolution of its own.
                TargetsResolver resolver = new TargetsResolver(index, options.maxTargets(), invocation -> Proxies.targets(invocation, context));
                return new Summaries(index, resolver, SpringFlow.models(), options);
            });
            List<MethodRef> all = methods != null ? methods : applicationMethods(index);
            return new FlowSearch(summaries, analysed == null ? all : all.stream().filter(analysed::contains).toList());
        });
    }

    /** Every application method with code, in class file order. */
    private static List<MethodRef> applicationMethods(CodeIndex index) {
        List<MethodRef> all = new ArrayList<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (MethodInfo method : type.methods()) {
                if (method.hasCode()) {
                    all.add(method.ref());
                }
            }
        }
        return all;
    }

    /**
     * What {@code map} holds for a call naming {@code method}, by {@code key}: the method's own entry or, as the JVM
     * resolves the call (JVMS 5.4.3.3), the entry of the inherited method it runs. A definition listing
     * {@code CrudRepository#findById} is so matched by a call naming {@code OrderRepository#findById}, as the reference
     * {@code CrudRepository#findById(..)} is.
     */
    private static <K, V> V listedFor(Map<K, V> map, MethodRef method, java.util.function.Function<MethodRef, K> key, CodeIndex index) {
        V own = map.get(key.apply(method));
        if (own != null || method.name().startsWith("<")) {
            return own;
        }
        return index.hierarchy().resolve(method.owner(), method.key()).map(MethodInfo::ref).filter(resolved -> !resolved.equals(method))
                .map(resolved -> map.get(key.apply(resolved))).orElse(null);
    }

    /** A source or sink: a reference matched as {@code ==} matches it, or the methods a definition or subquery listed. */
    private static FlowSearch.Endpoint endpoint(FlowDef.Endpoint endpoint, FunctionContext context, Map<MethodRef, Fact<?>> listed,
            CodeIndex index) {
        return switch (endpoint) {
            case FlowDef.Ref ref -> method -> CodeMatchers.METHOD.match(method, ref.method(), Matcher.Reach.BRANCH, context).value();
            case FlowDef.Methods methods -> {
                Map<MethodRef, Tri> truths = new HashMap<>();
                for (Fact<?> fact : methods.methods()) {
                    MethodRef method = (MethodRef) fact.value();
                    truths.merge(method, fact.truth(), Tri::or);
                    listed.putIfAbsent(method, fact.withValue(null));
                }
                yield method -> {
                    Tri truth = listedFor(truths, method, each -> each, index);
                    return truth == null ? Tri.FALSE : truth;
                };
            }
            case FlowDef.Parameters ignored -> throw new IllegalArgumentException("Parameters are read by parameters() or sinkParameters()");
            case FlowDef.Calls ignored -> throw new IllegalArgumentException("Call sites are a waypoint's, read by waypoint()");
        };
    }

    /** Parameters a definition or subquery listed as a sink: values reaching them as calls' arguments. */
    private static FlowSearch.SinkParameters sinkParameters(FlowDef.Parameters endpoint, Map<Parameter, Fact<?>> reaching, CodeIndex index) {
        Map<Parameter, Tri> truths = new HashMap<>();
        Map<MethodRef, Tri> methods = new HashMap<>();
        for (Fact<?> fact : endpoint.parameters()) {
            Parameter parameter = (Parameter) fact.value();
            truths.merge(parameter, fact.truth(), Tri::or);
            methods.merge(parameter.method(), fact.truth(), Tri::or);
            // A parameter listed twice: the label of its surest row.
            Fact<?> label = fact.withValue(null);
            reaching.merge(parameter, label, (known, other) -> known.truth() != Tri.TRUE && other.truth() == Tri.TRUE ? other : known);
        }
        return new FlowSearch.SinkParameters() {
            @Override
            public Tri matches(MethodRef method, int position) {
                Tri truth = listedFor(truths, method, each -> new Parameter(each, position), index);
                return truth == null ? Tri.FALSE : truth;
            }

            @Override
            public Tri method(MethodRef method) {
                Tri truth = listedFor(methods, method, each -> each, index);
                return truth == null ? Tri.FALSE : truth;
            }
        };
    }

    /** Parameters a definition or subquery listed: values entering their methods. */
    private static FlowSearch.Parameters parameters(FlowDef.Parameters endpoint, Map<Parameter, Fact<?>> entering) {
        Map<Parameter, Tri> truths = new HashMap<>();
        for (Fact<?> fact : endpoint.parameters()) {
            Parameter parameter = (Parameter) fact.value();
            truths.merge(parameter, fact.truth(), Tri::or);
            entering.putIfAbsent(parameter, fact.withValue(null));
        }
        return (method, index) -> truths.getOrDefault(new Parameter(method, index), Tri.FALSE);
    }

    /**
     * A field ({@code B#foo}), or every instance field a class declares ({@code B}). A class that isn't the
     * application's ({@code String}, {@code UUID}) is followed as a value instead: its fields are a library's.
     */
    private static FlowSearch.Subject subject(Object written, CodeIndex index, FunctionContext context) {
        return switch (written) {
            case MemberRef.Field ref -> new FlowSearch.Subject() {
                @Override
                public Tri field(FieldRef field) {
                    return CodeMatchers.FIELD.match(field, ref, Matcher.Reach.BRANCH, context).value();
                }

                @Override
                public List<FieldRef> heldBy(TypeName type) {
                    return CodeMatchers.type(type, ref.owner(), Matcher.Reach.BRANCH, context).value() == Tri.FALSE ? List.of()
                            : declared(index, type, ref.name()).map(List::of).orElse(List.of());
                }
            };
            case TypeSym symbol -> {
                List<FieldRef> fields = new ArrayList<>();
                boolean application = false;
                for (String name : context.scan().vocabulary().resolve(symbol).names()) {
                    application |= index.origin(TypeName.of(name)) == Origin.APPLICATION;
                    index.type(TypeName.of(name)).filter(type -> index.origin(type.name()) == Origin.APPLICATION)
                            .ifPresent(type -> type.fields().stream().filter(field -> !field.is(AccessFlag.STATIC))
                                    .forEach(field -> fields.add(CodeTypes.field(type.name(), field))));
                }
                boolean asValue = !application;
                // Where the vocabulary resolves no name (a class missing from the classpath), its spellings are compared as written.
                Set<String> spelled = new TreeSet<>(context.scan().vocabulary().resolve(symbol).names());
                if (spelled.isEmpty()) {
                    symbol.candidates().forEach(candidate -> spelled.add(candidate.name()));
                }
                Set<String> names = new TreeSet<>(fields.stream().map(FieldRef::name).toList());
                yield new FlowSearch.Subject() {
                    @Override
                    public Tri field(FieldRef field) {
                        return names.contains(field.name()) ? CodeMatchers.type(field.owner(), symbol, Matcher.Reach.BRANCH, context).value() : Tri.FALSE;
                    }

                    @Override
                    public List<FieldRef> heldBy(TypeName type) {
                        return fields.isEmpty() || CodeMatchers.type(type, symbol, Matcher.Reach.BRANCH, context).value() == Tri.FALSE ? List.of() : fields;
                    }

                    @Override
                    public Tri value(TypeName type) {
                        if (!asValue) {
                            return Tri.FALSE;
                        }
                        return spelled.contains(type.binaryName()) ? Tri.TRUE : CodeMatchers.type(type, symbol, Matcher.Reach.BRANCH, context).value();
                    }
                };
            }
            default -> throw new IllegalArgumentException("A flow's subject is a field or a class, not " + written);
        };
    }

    /** The instance field {@code name} an object of {@code type} has: its own, or the nearest superclass's. */
    private static Optional<FieldRef> declared(CodeIndex index, TypeName type, String name) {
        Optional<TypeName> current = Optional.of(type);
        int guard = 0;
        while (current.isPresent() && guard++ < 64) {
            Optional<TypeInfo> info = index.type(current.get());
            if (info.isEmpty()) {
                return Optional.empty();
            }
            for (FieldInfo field : info.get().fields()) {
                if (field.name().equals(name) && !field.is(AccessFlag.STATIC)) {
                    return Optional.of(CodeTypes.field(info.get().name(), field));
                }
            }
            current = info.get().superclass();
        }
        return Optional.empty();
    }
}
