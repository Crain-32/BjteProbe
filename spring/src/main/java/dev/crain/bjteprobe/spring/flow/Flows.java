package dev.crain.bjteprobe.spring.flow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.calls.Chop;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * What {@code flow} means for a Spring application: {@link FlowSearch} over the application's methods, with calls
 * resolved knowing the scan's beans and answered by summaries nested {@code callDepth} deep, which is also how many
 * callers up a value is followed. Objects of one allocation site are read {@code flowDepth} deep on a path. Endpoints
 * are matched as {@code m == A#x(..)} matches: a method of that name and parameters on the type or a subtype; the
 * subject as {@code f == B#foo}.
 *
 * <p>The search (every application method analysed once) is kept per scan and version context, {@code callDepth},
 * and source: a source's application methods aren't summarised, so their results stay visible as values. It doesn't
 * depend on {@code flowDepth}, which bounds only the walk each statement makes over it.
 */
public final class Flows {
    public static final FlowDef<FlowRow> FLOW = FlowDef.of(FlowRow.TYPE, CodeTypes.METHOD, Flows::evaluate).withParameters(CodeTypes.PARAMETER);

    /** What a search is kept under: its depth and the application methods it leaves unsummarised. */
    private record SearchKey(long callDepth, Set<MethodRef> opaque, List<Assumption> assumptions, LiveCode live, Set<MethodRef> top) {
    }

    /** What the summaries a search reads are kept under: as a search, but for the methods it analyses. */
    private record SummariesKey(long callDepth, Set<MethodRef> opaque, List<Assumption> assumptions, LiveCode live) {
    }

    private Flows() {
    }

    private static Rows<FlowRow> evaluate(FlowDef.Request request, FunctionContext context) {
        long callDepth = context.setting(CodeSchema.CALL_DEPTH);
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
                .map(endpoint -> endpoint(endpoint, context, listed));
        // A sink of parameters: values reaching them as calls' arguments.
        Map<Parameter, Fact<?>> reaching = new HashMap<>();
        Optional<FlowSearch.SinkParameters> sinkParameters = request.sink().filter(FlowDef.Parameters.class::isInstance)
                .map(endpoint -> sinkParameters((FlowDef.Parameters) endpoint, reaching));
        Optional<FlowSearch.Endpoint> sink = request.sink().filter(endpoint -> !(endpoint instanceof FlowDef.Parameters))
                .map(endpoint -> endpoint(endpoint, context, listed));
        // A source's methods aren't summarised, so their results stay visible; parameters need nothing of the kind.
        Set<MethodRef> opaque = new TreeSet<>();
        source.ifPresent(endpoint -> methods.stream().filter(method -> endpoint.matches(method) != Tri.FALSE).forEach(opaque::add));
        // Only the methods between the ends are analysed as the top level (the chop, on the call graph flow's calls are
        // narrowed from); a callee outside it is still summarised where a call needs it.
        Sides sides = sides(context, index, source, parameters, sink, sinkParameters, request.returns(),
                request.sink().filter(endpoint -> applicationOnly(endpoint, index, context)).isPresent());
        if (sides.source().isPresent() && sides.source().get().isEmpty()) {
            // Nothing a source's value can reach: no flow, and nothing that could hide one.
            return new Rows<>(List.of(), Completeness.COMPLETE, List.of(), List.of());
        }
        FlowSearch search = search(context, index, methods, callDepth, opaque, sides.source().orElse(null));
        Optional<Set<MethodRef>> ends = sides.sink().map(sinkSide -> sides.source().map(sourceSide -> Chop.between(sinkSide, sourceSide))
                .orElse(sinkSide));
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
        for (FlowSearch.Hit hit : result.hits()) {
            FlowRow row = new FlowRow(hit.start(), hit.end(), hit.param(), hit.at(), hit.kind().name(), hit.field(), hit.site(), hit.via(),
                    hit.origin());
            String what = hit.field() == null ? "the value" : hit.field().owner().simpleName() + "." + hit.field().name();
            Fact<FlowRow> fact = Fact.of(row).withTruth(hit.truth()).because(new Evidence(what + " read from " + hit.origin() + " in "
                    + hit.via().owner().simpleName() + "#" + CodeTypes.name(hit.via()), hit.site()));
            for (FlowSearch.Note note : hit.notes()) {
                fact = fact.because(new Evidence(note.text(), note.at()));
            }
            Fact<?> reached = hit.param() < 0 ? null : reaching.get(new Parameter(hit.end(), hit.param()));
            if (reached != null) {
                fact = fact.and(reached);
            }
            for (MethodRef end : List.of(hit.start(), hit.end())) {
                Fact<?> label = listed.get(end);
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
        return new Rows<>(facts, result.complete() ? Completeness.COMPLETE : Completeness.PARTIAL, result.gaps(), List.of());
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
            sourceSide = Optional.of(Chop.forward(edges, edges.calling(method -> source.get().matches(method) != Tri.FALSE)));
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
            sourceSide = Optional.of(Chop.forward(edges, entered));
        }
        Optional<Set<MethodRef>> sinkSide = Optional.empty();
        if (applicationSink && (sink.isPresent() || sinkParameters.isPresent())) {
            java.util.function.Predicate<MethodRef> sinks = sinkParameters.<java.util.function.Predicate<MethodRef>>map(
                    listed -> method -> listed.method(method) != Tri.FALSE).orElseGet(() -> method -> sink.get().matches(method) != Tri.FALSE);
            Set<MethodRef> starts = new TreeSet<>(edges.calling(sinks));
            if (returns) {
                edges.methods().stream().filter(sinks).forEach(starts::add);
            }
            sinkSide = Optional.of(Chop.backward(edges, starts));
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
        };
        return !owners.isEmpty() && owners.stream().allMatch(owner -> index.origin(owner) == Origin.APPLICATION);
    }

    /**
     * The search with no source, every application method summarised: the one a sink-only flow uses, and whose call-site
     * index {@code targets(c)}, {@code proxied(c)} and {@code advice(c)} read. Built once per scan, version context and
     * {@code callDepth}, on the first use.
     */
    static FlowSearch search(FunctionContext context) {
        long callDepth = context.setting(CodeSchema.CALL_DEPTH);
        CodeIndex index = context.scan().require(CodeIndex.class);
        return search(context, index, null, callDepth, Set.of());
    }

    /** @param methods the application's methods, or null to list them only if the search isn't built yet */
    private static FlowSearch search(FunctionContext context, CodeIndex index, List<MethodRef> methods, long callDepth, Set<MethodRef> opaque) {
        return search(context, index, methods, callDepth, opaque, null);
    }

    /**
     * @param top the methods analysed as the top level (a chop), or null for every application method: the search
     *            {@code targets(c)}'s call-site index reads
     */
    private static FlowSearch search(FunctionContext context, CodeIndex index, List<MethodRef> methods, long callDepth, Set<MethodRef> opaque,
            Set<MethodRef> top) {
        // Keyed by the statement's assumptions too: the bean resolution reads them (profiles decide which beans count).
        // And by ignoreDeadCode: a hand-made object counts only in code an entry point reaches, which depends on the
        // domains in scope (LiveCode's contributors).
        LiveCode live = LiveCode.of(context);
        List<Assumption> assumptions = List.copyOf(context.assumptions());
        Set<MethodRef> analysed = top == null ? null : Set.copyOf(top);
        return context.memo(new SearchKey(callDepth, opaque, assumptions, live, analysed), () -> {
            // The summaries are kept apart from the search, so searches over different chops with the same source share them.
            Summaries summaries = context.memo(new SummariesKey(callDepth, opaque, assumptions, live), () -> {
                Summaries.Options options = Summaries.Options.DEFAULTS.withMaxDepth((int) Math.min(callDepth, Integer.MAX_VALUE))
                        .summarizing(method -> index.origin(method.owner()) == Origin.APPLICATION && !opaque.contains(method))
                        // A source may be one of the methods a call may run: such a call stays a value naming the
                        // call, whichever others it may run, so FlowSearch finds the source among its targets. Without it,
                        // feed.read() (FeedA#read or FeedB#read) with source FeedA#read is FeedB#read's summary alone.
                        .keepingCallsOf(opaque::contains);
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

    /** A source or sink: a reference matched as {@code ==} matches it, or the methods a definition or subquery listed. */
    private static FlowSearch.Endpoint endpoint(FlowDef.Endpoint endpoint, FunctionContext context, Map<MethodRef, Fact<?>> listed) {
        return switch (endpoint) {
            case FlowDef.Ref ref -> method -> CodeMatchers.METHOD.match(method, ref.method(), Matcher.Reach.BRANCH, context).value();
            case FlowDef.Methods methods -> {
                Map<MethodRef, Tri> truths = new HashMap<>();
                for (Fact<?> fact : methods.methods()) {
                    MethodRef method = (MethodRef) fact.value();
                    truths.merge(method, fact.truth(), Tri::or);
                    listed.putIfAbsent(method, fact.withValue(null));
                }
                yield method -> truths.getOrDefault(method, Tri.FALSE);
            }
            case FlowDef.Parameters ignored -> throw new IllegalArgumentException("Parameters are read by parameters() or sinkParameters()");
        };
    }

    /** Parameters a definition or subquery listed as a sink: values reaching them as calls' arguments. */
    private static FlowSearch.SinkParameters sinkParameters(FlowDef.Parameters endpoint, Map<Parameter, Fact<?>> reaching) {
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
            public Tri matches(MethodRef method, int index) {
                return truths.getOrDefault(new Parameter(method, index), Tri.FALSE);
            }

            @Override
            public Tri method(MethodRef method) {
                return methods.getOrDefault(method, Tri.FALSE);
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
