package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayDeque;
import dev.crain.bjteprobe.code.GenericType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Where a subject (one field, or every field of a class) may flow: into a sink's parameters, out of a source's
 * return, or from one to the other.
 *
 * <p>Every method given is analysed once, as the top level, with calls answered by the {@link Summaries}. A value is
 * read where it ends (a sink's argument, or for a source alone, wherever it leaves analysed code) and searched for
 * the subject: a read of one of its fields, or an object holding one. Where the value still depends on the method's
 * parameters or {@code this}, it is followed up through each caller by substitution, as far as it goes (round a
 * recursion cycle as an opaque value of its sources, see {@code lift}); so sinks are found from their side, and a source and sink together never run per
 * (source, sink) pair. A source's methods must not be summarised (see {@link Summaries.Options#summarizing}), so its
 * results stay {@link Val.Call}s that say where a value came out.
 *
 * <p>An object is read through what its constructor and the method stored in it. Objects that refer to each other (an
 * owner and its pets) are read once on each path: an object met again inside itself is not read again, since what it
 * holds is already reported at the shorter place, and that cuts nothing. Objects of one allocation site nested in each
 * other with new values each time (a tree a constructor builds) are read at most {@code flowDepth} deep on a path, the
 * {@code flowDepth} setting ({@link #FLOW_DEPTH} by default).
 *
 * <p>A hit is a flow that may happen. The result is partial when something could hide one: a value cut where it was
 * read ({@code FLOW_CUT}, also where objects of one allocation site nest deeper than {@code flowDepth}), an object
 * holding the subject given to a call nothing models ({@code FLOW_UNMODELLED}), a value still changing as it goes
 * round a recursion cycle a fourth time ({@code FLOW_CYCLE}), or a value returned by a call inside a recursion cycle
 * whose summaries couldn't be solved ({@code SUMMARY_CYCLE}, {@code SUMMARY_DEPTH}). The statement's timeout bounds the
 * cost. Not seen: values stored in the heap (a field, a library's collection) by one method and read back by another.
 *
 * <p>Not thread-safe; keep one per {@link Summaries}.
 */
public final class FlowSearch {
    /**
     * How deeply objects of one allocation site may nest on a path before the walk stops there, partial: the default of
     * the {@code flowDepth} setting ({@code CodeSchema.FLOW_DEPTH}, which has the same default).
     */
    public static final int FLOW_DEPTH = 16;

    /**
     * How the value at the end relates to the subject: {@code DIRECT}, a copy of it; {@code DERIVED}, computed from it;
     * {@code CUT}, seen only among the sources of a value the analysis cut.
     */
    public enum Kind { DIRECT, DERIVED, CUT }

    /** What a flow follows. */
    public interface Subject {
        /** Whether a field read is one of the subject's fields: UNKNOWN where the class hierarchy is incomplete. */
        Tri field(FieldRef field);

        /** The subject's fields an object of static type {@code type} holds: none unless it is (a subtype of) their class. */
        List<FieldRef> heldBy(TypeName type);

        /**
         * Whether a value of static type {@code type} is itself the subject, not an object holding it: a class whose
         * fields the scan can't read ({@code String}), followed as a value. FALSE by default.
         */
        default Tri value(TypeName type) {
            return Tri.FALSE;
        }
    }

    /** A source or sink: which methods it is. */
    @FunctionalInterface
    public interface Endpoint {
        Tri matches(MethodRef method);
    }

    /** A source of parameters: values entering a method by its parameter {@code index} (from 0, not counting {@code this}). */
    @FunctionalInterface
    public interface Parameters {
        Tri matches(MethodRef method, int index);
    }

    /**
     * A sink given as parameters: values entering method {@code method} by its parameter {@code index} (from 0, not
     * counting {@code this}) as a call's arguments. {@link #method} says which methods have any, for finding the calls.
     */
    public interface SinkParameters {
        Tri matches(MethodRef method, int index);

        /** Whether some parameter of {@code method} is listed. */
        Tri method(MethodRef method);
    }

    /**
     * One flow that may happen.
     *
     * @param start  the source the subject came out of; for a sink alone, the method whose code shows the subject
     *               reaching the sink (the sink's method, or a caller of it)
     * @param end    the sink, or for a source alone, where the value leaves analysed code: a method nothing models, a
     *               method returning it with no caller here, or the method storing it in a field
     * @param param  the sink's parameter, or -1 for a return or a field
     * @param at     where in the value the subject is: {@code arg1}, {@code arg0.salary}, {@code return[].salary},
     *               {@code this.cache}
     * @param field  the subject's field found there; null where the value itself is the subject ({@link Subject#value})
     * @param via    the method whose code connects them: where the subject was found
     * @param origin where the subject was read from, in {@code via}'s terms
     * @param truth  TRUE, or UNKNOWN when an endpoint or the subject matched only as far as the classpath shows
     * @param notes  the notes of a row whose source or sink was matched at a call that several candidates could serve:
     *               an {@code AMBIGUOUS: ...} text, at that call. The row still holds ("may flow"): the call is read as
     *               a branch, each candidate one the application may take. The source's call's note first, then the
     *               sink's
     * @param route  the calls the value crossed, source to sink, in order: the source's call and each call its result
     *               was returned across, then each call it was passed down through, then the sink's call. Round a
     *               recursion cycle it goes once, keeping the calls inside it; each call appears once
     * @param cycle  the methods of the recursion cycle the route left a loop of (it could go round again), sorted; empty
     *               where it entered none
     */
    public record Hit(MethodRef start, MethodRef end, int param, String at, Kind kind, FieldRef field, Location site, MethodRef via,
            String origin, Tri truth, List<Note> notes, List<Crossing> route, List<MethodRef> cycle) {
        /**
         * Shortest route first, then by its calls' places, then by the rest: a row per route. Not by its cycle: a route
         * reached going round a cycle and the same route reached without is one row.
         */
        static final Comparator<Hit> ORDER = Comparator.comparingInt((Hit hit) -> hit.route().size())
                .thenComparing(hit -> hit.route().stream().map(Crossing::render).toList().toString())
                .thenComparing(Hit::start).thenComparing(Hit::end).thenComparingInt(Hit::param)
                .thenComparing(Hit::at).thenComparing(hit -> hit.field() == null ? "" : hit.field().render()).thenComparing(Hit::kind)
                .thenComparing(hit -> hit.site().render()).thenComparing(Hit::via).thenComparing(Hit::origin).thenComparing(Hit::truth)
                .thenComparing(hit -> hit.notes().toString()).thenComparing(hit -> hit.route().toString());

        public Hit {
            notes = List.copyOf(notes);
            route = List.copyOf(route);
            cycle = List.copyOf(cycle);
        }
    }

    /**
     * A call a value crossed: where it is ({@code site}, in the calling method), and the method it ran there, which the
     * value came out of (a source, a method returning it) or went into (a callee, a sink).
     */
    public record Crossing(Site site, MethodRef runs) {
        public String render() {
            return site.render() + " -> " + runs.owner().simpleName() + "#" + runs.name();
        }
    }

    /** Why a row's source or sink is only one of a call's candidates: the call's note, at the call. */
    public record Note(String text, Location at) {
        @Override
        public String toString() {
            return text + " @ " + at.render();
        }
    }

    /** The hits, in a stable order, and why the result may be missing some ({@code complete} when nothing). */
    public record Result(List<Hit> hits, List<Diagnostic> gaps, boolean timedOut) {
        public Result {
            hits = List.copyOf(hits);
            gaps = gaps.stream().sorted().distinct().toList();
        }

        public Result(List<Hit> hits, List<Diagnostic> gaps) {
            this(hits, gaps, false);
        }

        public boolean complete() {
            return gaps.isEmpty();
        }
    }

    /**
     * A call some analysed method makes: a call instruction, a function a model applied, or an allocation; the methods
     * the call resolver says it may run, and whether a model or summary answers it. {@code handlers} are what a
     * dispatcher runs in their place (a JDK proxy's {@code InvocationHandler#invoke}): the call reaches them, as a sink
     * or on the way below a source, though no summary answers it with them. {@code ambiguous} says why the targets and
     * handlers are each only possibly run. {@code empty}: the call runs none of the application's methods (the
     * resolver knows nothing fills its receiver); {@code gaveUp}: the class hierarchy didn't list what it may run.
     */
    public record CallSite(MethodRef in, Invocation invocation, List<MethodRef> targets, boolean answered, List<MethodRef> handlers,
            Optional<String> ambiguous, boolean branch, Optional<CallResolver.Empty> empty, Optional<CallResolver.GaveUp> gaveUp) {
        public CallSite(MethodRef in, Invocation invocation, List<MethodRef> targets, boolean answered) {
            this(in, invocation, targets, answered, List.of(), Optional.empty(), true, Optional.empty(), Optional.empty());
        }

        /** A call as the resolver's dispatch says, with its empty and "gave up" marks. */
        CallSite(MethodRef in, Invocation invocation, CallResolver.Dispatch dispatch, boolean answered) {
            this(in, invocation, dispatch.targets(), answered, dispatch.handlers(), dispatch.ambiguous(), dispatch.branch(), dispatch.empty(),
                    dispatch.gaveUp());
        }

        /** The targets, then the handlers: every method the call reaches. */
        public List<MethodRef> reached() {
            if (handlers.isEmpty()) {
                return targets;
            }
            List<MethodRef> all = new ArrayList<>(targets);
            handlers.stream().filter(handler -> !all.contains(handler)).forEach(all::add);
            return all;
        }
    }

    /**
     * The method of a call an endpoint matched: the one it names, one it may run, or a handler a dispatcher runs; how
     * sure, and the note when it is one of several candidates (an ambiguous call).
     */
    private record Match(MethodRef method, Tri truth, boolean handler, Optional<String> reason) {
    }

    /**
     * Where a value ends: its method, parameter (-1: none) and place, and {@code bci}, where in the method that
     * found it it ends ({@link Integer#MAX_VALUE} for its return).
     */
    private record Exit(MethodRef end, int param, Location site, int bci, String slot, Optional<JvmType> declared, Tri truth,
            Optional<String> reason, List<Note> through, Optional<Site> call) {
        Exit {
            through = List.copyOf(through);
        }

        Exit(MethodRef end, int param, Location site, int bci, String slot, Optional<JvmType> declared, Tri truth, Optional<String> reason) {
            this(end, param, site, bci, slot, declared, truth, reason, List.of(), Optional.empty());
        }

        /** This exit, at a call: the last call its rows' routes cross. */
        Exit at(Site call) {
            return new Exit(end, param, site, bci, slot, declared, truth, reason, through, Optional.of(call));
        }

        Exit(MethodRef end, int param, Location site, int bci, String slot, Optional<JvmType> declared, Tri truth) {
            this(end, param, site, bci, slot, declared, truth, Optional.empty());
        }

        /**
         * This exit, followed up through a call the class hierarchy gave up on, which may run the method the value is
         * in: UNKNOWN, with the call's note.
         */
        Exit through(Note note) {
            List<Note> all = new ArrayList<>(through);
            if (!all.contains(note)) {
                all.add(note);
            }
            return new Exit(end, param, site, bci, slot, declared, truth.and(Tri.UNKNOWN), reason, all, call);
        }
    }

    private final Summaries summaries;
    private final List<MethodRef> methods;
    /**
     * The methods a search looks for ends in (a sink's calls, a sink's returns, a source's callers): every one of
     * {@link #methods}, or a chop's ({@link #within}). Calls nothing follows are looked for in all of them.
     */
    private final List<MethodRef> ends;
    private final Map<MethodRef, Summaries.Analysis> analyses;
    private final Map<MethodRef, List<CallSite>> sites;
    private final Map<MethodRef, List<CallSite>> callers;
    /** Each call site, by where it is: how a call's value ({@link Val.Call}) finds the methods the call may run. */
    private final Map<Site, List<CallSite>> bySite;
    /**
     * Each method a call may run that the class hierarchy gave up listing, with those calls: a value entering it by a
     * parameter may come from one, and is followed up through it, UNKNOWN, with the call's reason.
     */
    private final Map<MethodRef, List<CallSite>> unlisted;
    /**
     * How many of {@link #methods} the index has read, in order: the index is built a method at a time, so a prime
     * ({@link #index(BooleanSupplier)}) can stop between two and the next use carries on where it stopped. Volatile only
     * so another thread can read the progress; the index itself is read and written under one lock (not thread-safe).
     */
    private volatile int next;
    /** The index is being built: a use from inside it (a call resolution that reads the index) sees it as it is so far. */
    private boolean indexing;
    /** Methods indexed by each thread, for tests and measurement ({@link #indexedByThisThread()}). */
    private static final ThreadLocal<long[]> INDEXED_BY_THREAD = ThreadLocal.withInitial(() -> new long[1]);

    /**
     * A search over {@code methods}, with calls answered by {@code summaries}.
     *
     * @param methods the methods to analyse: where sinks are looked for, and the callers a value is followed up through
     */
    public FlowSearch(Summaries summaries, List<MethodRef> methods) {
        this.summaries = summaries;
        this.methods = methods.stream().distinct().sorted().toList();
        this.ends = this.methods;
        this.analyses = new LinkedHashMap<>();
        this.sites = new LinkedHashMap<>();
        this.callers = new HashMap<>();
        this.bySite = new HashMap<>();
        this.unlisted = new HashMap<>();
    }

    /** A view of {@code whole}, indexed, whose searches start only in {@code top}: see {@link #within}. */
    private FlowSearch(FlowSearch whole, java.util.Set<MethodRef> top) {
        this.summaries = whole.summaries;
        this.methods = whole.methods;
        this.ends = whole.methods.stream().filter(top::contains).toList();
        this.analyses = whole.analyses;
        this.sites = whole.sites;
        this.callers = whole.callers;
        this.bySite = whole.bySite;
        this.unlisted = whole.unlisted;
        this.next = whole.next;
    }

    /**
     * This search, indexed, looking for ends only in {@code top}'s methods (a chop: a value is still followed up
     * through every caller, and calls nothing follows are still looked for in every method). For a statement over a
     * search kept for more methods than its chop.
     */
    public FlowSearch within(java.util.Set<MethodRef> top) {
        index();
        return new FlowSearch(this, top);
    }

    public Summaries summaries() {
        return summaries;
    }

    /**
     * The call-site index: the calls {@code method} makes (its call instructions, then the functions models applied,
     * then its allocations), built for every method on the first use and kept. None for a method not analysed here.
     */
    public List<CallSite> calls(MethodRef method) {
        index();
        return sites.getOrDefault(method, List.of());
    }

    /** The analysis of a method given here, as the index read it; empty for one not given or without code. */
    public Optional<Summaries.Analysis> analysis(MethodRef method) {
        index();
        return Optional.ofNullable(analyses.get(method));
    }

    /**
     * Flows of {@code subject} into {@code sink}'s parameters ({@code param} only, when given); with a
     * {@code source}, only those whose subject came out of one of its returns. Objects of one allocation site are read
     * at most {@code flowDepth} deep on a path (at least 1).
     */
    public Result toSink(Subject subject, Endpoint sink, Optional<Integer> param, Optional<Endpoint> source, int flowDepth) {
        return toSink(subject, sink, param, source, Optional.empty(), flowDepth);
    }

    /**
     * Flows of {@code subject} into {@code sink}'s parameters ({@code param} only, when given) from values entering
     * methods by {@code parameters}: a value is followed up from the sink through callers until it is one of those
     * parameters.
     */
    public Result toSink(Subject subject, Endpoint sink, Optional<Integer> param, Parameters parameters, int flowDepth) {
        return toSink(subject, sink, param, Optional.empty(), Optional.of(parameters), flowDepth);
    }

    /**
     * Flows of {@code subject} into the parameters {@code sink} lists, as calls' arguments: a call of a listed
     * parameter's method (named, run, or a handler run in its place) is a sink at that argument; with a {@code source}
     * or source {@code parameters}, only what came from it.
     */
    public Result toSink(Subject subject, SinkParameters sink, Optional<Endpoint> source, Optional<Parameters> parameters, int flowDepth) {
        if (source.isPresent() && parameters.isPresent()) {
            throw new IllegalArgumentException("A flow has one source: methods' returns or parameters");
        }
        return toSink(subject, sink::method, sink::matches, source, parameters, flowDepth);
    }

    private Result toSink(Subject subject, Endpoint sink, Optional<Integer> param, Optional<Endpoint> source, Optional<Parameters> parameters,
            int flowDepth) {
        return toSink(subject, sink, (method, index) -> param.isEmpty() || param.get().intValue() == index.intValue() ? Tri.TRUE : Tri.FALSE, source, parameters,
                flowDepth);
    }

    /** @param pinned which parameters of a matched method count: a pinned {@code param}, or a sink's listed parameters */
    private Result toSink(Subject subject, Endpoint sink, java.util.function.BiFunction<MethodRef, Integer, Tri> pinned, Optional<Endpoint> source,
            Optional<Parameters> parameters, int flowDepth) {
        index();
        Search search = new Search(subject, source, parameters, flowDepth);
        Map<MethodRef, Tri> sinks = new HashMap<>();
        for (MethodRef method : ends) {
            for (CallSite site : sites.getOrDefault(method, List.of())) {
                List<Val> args = site.invocation().args();
                List<JvmType> declared = parameters(site.invocation().method());
                Location at = location(site.invocation().site());
                int bci = site.invocation().site().bci();
                // Each method of the call the sink holds is a sink of its own: a row for each.
                for (Match end : matching(site, sink, sinks)) {
                    if (end.handler()) {
                        // A JDK proxy's handler receives the call's arguments in its Object[] parameter: each is an element there.
                        Tri pin = pinned.apply(end.method(), CallResolver.Dispatch.HANDLER_ARGS);
                        if (pin == Tri.FALSE) {
                            continue;
                        }
                        for (int i = 0; i < args.size(); i++) {
                            Exit exit = new Exit(end.method(), CallResolver.Dispatch.HANDLER_ARGS, at, bci, "arg" + CallResolver.Dispatch.HANDLER_ARGS + "[]",
                                    i < declared.size() ? Optional.of(declared.get(i)) : Optional.empty(), end.truth().and(pin), end.reason())
                                    .at(site.invocation().site());
                            search.walk(exit, args.get(i), method, exit.bci(), List.of(method), new HashSet<>());
                        }
                        continue;
                    }
                    for (int i = 0; i < args.size(); i++) {
                        Tri pin = pinned.apply(end.method(), i);
                        if (pin == Tri.FALSE) {
                            continue;
                        }
                        Exit exit = new Exit(end.method(), i, at, bci, "arg" + i, i < declared.size() ? Optional.of(declared.get(i)) : Optional.empty(),
                                end.truth().and(pin), end.reason()).at(site.invocation().site());
                        search.walk(exit, args.get(i), method, exit.bci(), List.of(method), new HashSet<>());
                    }
                }
            }
        }
        for (MethodRef method : methods) {
            Summaries.Analysis analysis = analyses.get(method);
            if (analysis != null) {
                search.unmodelled(method, analysis, gap -> !matching(gap, sink, sinks).isEmpty());
            }
        }
        return search.result();
    }

    /**
     * Flows of {@code subject} into the returns of {@code sink}'s methods (those analysed: the application's, with
     * code); with a source (a method's returns, or parameters), only what came from it. A value that depends on the
     * method's parameters is followed up through its callers, as for a sink's argument.
     */
    public Result toReturn(Subject subject, Endpoint sink, Optional<Endpoint> source, Optional<Parameters> parameters, int flowDepth) {
        if (source.isPresent() && parameters.isPresent()) {
            throw new IllegalArgumentException("A flow has one source: methods' returns or parameters");
        }
        index();
        Search search = new Search(subject, source, parameters, flowDepth);
        for (MethodRef method : ends) {
            Summaries.Analysis analysis = analyses.get(method);
            if (analysis == null || analysis.flow().returned().isEmpty()) {
                continue;
            }
            Tri matches = sink.matches(method);
            if (matches == Tri.FALSE) {
                continue;
            }
            Exit exit = new Exit(method, -1, Location.member(method.owner().binaryName(), method.key().render()), Integer.MAX_VALUE, "return",
                    Optional.of(JvmType.returnType(method.descriptor())), matches);
            search.walk(exit, analysis.flow().returned().get(), method, Integer.MAX_VALUE, List.of(method), new HashSet<>());
        }
        return search.result();
    }

    /**
     * Flows of {@code subject} from values entering methods by {@code parameters} to wherever they leave analysed code,
     * as {@link #fromSource} reads a source's results: below those methods.
     */
    public Result fromParameters(Subject subject, Parameters parameters, int flowDepth) {
        index();
        Set<MethodRef> entered = new TreeSet<>();
        for (MethodRef method : ends) {
            int count = parameters(method).size();
            for (int i = 0; i < count; i++) {
                if (parameters.matches(method, i) != Tri.FALSE) {
                    entered.add(method);
                    break;
                }
            }
        }
        return leaving(new Search(subject, Optional.empty(), Optional.of(parameters), flowDepth), entered, Optional.empty());
    }

    /**
     * Flows of {@code subject} out of {@code source}'s returns to wherever they leave analysed code: the parameters
     * of a call nothing models, the return of a method with no caller here, a static field, or a field of
     * {@code this} in a method with no caller here. It looks only where a source's result can reach: below a caller
     * of the source or a method that (transitively) calls one. Objects of one allocation site are read at most
     * {@code flowDepth} deep on a path (at least 1).
     */
    public Result fromSource(Subject subject, Endpoint source, int flowDepth) {
        index();
        Map<MethodRef, Tri> matched = new HashMap<>();
        Set<MethodRef> calling = new TreeSet<>();
        for (MethodRef method : ends) {
            if (sites.getOrDefault(method, List.of()).stream().anyMatch(site -> !matching(site, source, matched).isEmpty())) {
                calling.add(method);
            }
        }
        return leaving(new Search(subject, Optional.of(source), Optional.empty(), flowDepth), calling, Optional.of(source));
    }

    /**
     * Where values that start in {@code starts} (methods calling a source, or taking its parameters) leave analysed
     * code: below those methods and their callers. A call of the source itself isn't where one leaves.
     */
    private Result leaving(Search search, Set<MethodRef> starts, Optional<Endpoint> source) {
        Map<MethodRef, Tri> matched = new HashMap<>();
        Set<MethodRef> above = new TreeSet<>();
        Deque<MethodRef> work = new ArrayDeque<>(starts);
        while (!work.isEmpty()) {
            MethodRef method = work.removeFirst();
            if (above.add(method)) {
                callers.getOrDefault(method, List.of()).forEach(caller -> work.add(caller.in()));
            }
        }
        Set<MethodRef> reach = new TreeSet<>();
        work.addAll(above);
        while (!work.isEmpty()) {
            MethodRef method = work.removeFirst();
            if (analyses.containsKey(method) && reach.add(method)) {
                sites.getOrDefault(method, List.of()).forEach(site -> work.addAll(site.reached()));
            }
        }
        for (MethodRef method : reach) {
            Summaries.Analysis analysis = analyses.get(method);
            boolean entry = callers.getOrDefault(method, List.of()).isEmpty();
            for (CallSite site : sites.getOrDefault(method, List.of())) {
                if (site.answered() || source.isPresent() && !matching(site, source.get(), matched).isEmpty()) {
                    continue;
                }
                List<Val> args = site.invocation().args();
                List<JvmType> declared = parameters(site.invocation().method());
                for (int i = 0; i < args.size(); i++) {
                    Exit exit = new Exit(site.invocation().method(), i, location(site.invocation().site()), site.invocation().site().bci(), "arg" + i,
                            i < declared.size() ? Optional.of(declared.get(i)) : Optional.empty(), Tri.TRUE).at(site.invocation().site());
                    search.walk(exit, args.get(i), method, exit.bci(), List.of(method), new HashSet<>());
                }
            }
            if (entry && analysis.flow().returned().isPresent()) {
                search.walk(new Exit(method, -1, Location.member(method.owner().binaryName(), method.key().render()), Integer.MAX_VALUE, "return",
                        Optional.of(JvmType.returnType(method.descriptor())), Tri.TRUE), analysis.flow().returned().get(), method, Integer.MAX_VALUE, List.of(method),
                        new HashSet<>());
            }
            for (FieldWrite write : analysis.flow().writes()) {
                Optional<String> slot = write.base().isEmpty() ? Optional.of(write.field().owner().simpleName() + "." + write.field().name())
                        : entry && Val.path(write.base().get()).map(FlowSearch::root).filter(Source.This.class::isInstance).isPresent()
                                ? Val.path(write.base().get()).map(path -> path.render() + "." + write.field().name())
                                : Optional.empty();
                if (slot.isPresent()) {
                    search.walk(new Exit(method, -1, location(write.site()), write.site().bci(), slot.get(), Optional.of(write.field().type()), Tri.TRUE),
                            write.value(), method, write.site().bci(), List.of(method), new HashSet<>());
                }
            }
        }
        return search.result();
    }

    // ---- The call graph ----

    private void index() {
        index(() -> false, true);
    }

    /**
     * Builds the call-site index as the first use would, method by method in the same order, asking {@code stop} after
     * each; a later call, or any use, carries on from there. Returns whether the index is complete. A call from inside the
     * index being built returns at once, as a use from there does. For a prime: the call-site index ready before the first
     * statement that reads it. Where reading a method throws, the exception is thrown and the method is left for the next
     * use, which reads it again (and throws, as it would have with no prime, then keeps the index as far as it got).
     */
    public boolean index(BooleanSupplier stop) {
        return index(stop, false);
    }

    /** @param use a use of the index: one that throws keeps the index as far as it got, and the rest isn't read */
    private boolean index(BooleanSupplier stop, boolean use) {
        if (indexing || next == methods.size()) {
            return next == methods.size();
        }
        indexing = true;
        try {
            while (next < methods.size()) {
                // A cancellation check at each method of the index. A method cancelled half-read is read again by the
                // next use.
                dev.crain.bjteprobe.core.Cancellation.check();
                indexOne(methods.get(next));
                next++;
                INDEXED_BY_THREAD.get()[0]++;
                if (next < methods.size() && stop.getAsBoolean()) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException | Error failed) {
            if (use && !(failed instanceof dev.crain.bjteprobe.core.Cancellation.Cancelled)) {
                // A use that failed keeps the index as far as it got, and the rest isn't tried again.
                next = methods.size();
            }
            throw failed;
        } finally {
            indexing = false;
        }
    }

    /** How many methods the index has read so far, of {@link #methodCount()}. */
    public int indexedMethods() {
        return next;
    }

    /** How many methods the index reads: those given here. */
    public int methodCount() {
        return methods.size();
    }

    /** How many methods this thread has indexed, in every search so far: for tests and measurement. */
    public static long indexedByThisThread() {
        return INDEXED_BY_THREAD.get()[0];
    }

    private void indexOne(MethodRef method) {
        Optional<Summaries.Analysis> analysis = summaries.analysis(method);
        if (analysis.isEmpty()) {
            return;
        }
        analyses.put(method, analysis.get());
        List<CallSite> list = new ArrayList<>();
        for (CallFact call : analysis.get().flow().calls()) {
            CallResolver.Dispatch dispatch = summaries.dispatch(call.invocation());
            list.add(new CallSite(method, call.invocation(), dispatch, summaries.answers(call.invocation())));
        }
        for (Invocation applied : analysis.get().applied()) {
            list.add(new CallSite(method, applied, List.of(applied.method()), summaries.summarizes(applied.method())));
        }
        for (Invocation allocation : allocations(analysis.get().flow())) {
            list.add(new CallSite(method, allocation, List.of(allocation.method()), summaries.summarizes(allocation.method())));
        }
        sites.put(method, list);
        for (CallSite site : list) {
            bySite.computeIfAbsent(site.invocation().site(), key -> new ArrayList<>()).add(site);
            for (MethodRef target : new LinkedHashSet<>(site.targets())) {
                callers.computeIfAbsent(target, key -> new ArrayList<>()).add(site);
            }
            site.gaveUp().ifPresent(gaveUp -> gaveUp.unlisted().forEach(target -> unlisted.computeIfAbsent(target, key -> new ArrayList<>()).add(site)));
        }
    }

    /** Each {@code new} on a path that can run, as a call of its constructor on the object it builds. */
    private static List<Invocation> allocations(Flow flow) {
        List<Invocation> all = new ArrayList<>();
        for (Block block : flow.body().blocks()) {
            if (!flow.reachable().contains(block.id())) {
                continue;
            }
            for (Stmt statement : block.statements()) {
                if (statement instanceof Stmt.Assign assign && assign.expr() instanceof Expr.New
                        && flow.value(assign.target()).orElse(null) instanceof Val.Obj object) {
                    all.add(new Invocation(object.site(), Expr.InvokeKind.SPECIAL, new MethodRef(object.type(), object.constructor()),
                            Optional.of(object), object.args()));
                }
            }
        }
        return all;
    }

    /**
     * The methods of a site that {@code endpoint} matches, each a source or sink of its own: the method the call names,
     * where the endpoint holds it and it isn't one the call may run, as sure as its match and with no note; then each the
     * call may run (the named one among them, where it is one), then each handler a dispatcher runs in their place, that
     * it holds. One it may run or a handler, where several candidates could serve
     * the call, is reached on one branch: as sure as the match, with the site's {@code AMBIGUOUS} note.
     *
     * <p>Every candidate the endpoint matches is a match, each labelled as it is with the endpoint that method alone,
     * not only the first that matches TRUE: a sink set holding two of a call's targets gives a row for each, each with
     * the call's note, and no wrong FALSE for the second.
     *
     * <p>Where the endpoint holds the method the call names, that method is a match, and so is each it may run that the
     * endpoint holds. {@code sink Channel#send(..)} at {@code channel.send(m)} gives {@code -> Channel#send},
     * {@code -> MailChannel#send [AMBIGUOUS]} and {@code -> SmsChannel#send [AMBIGUOUS]}. A source is matched the same
     * way: each method of the call it holds is a source of its own, so a source holding the named method also gives
     * each target it holds its row ({@code source Feed#read(..)}: {@code Feed#read}, {@code FeedA#read [AMBIGUOUS]},
     * {@code FeedB#read [AMBIGUOUS]}; see {@code flow} in docs/query-language.md).
     */
    private static List<Match> matching(CallSite site, Endpoint endpoint, Map<MethodRef, Tri> memo) {
        return matching(site.invocation(), new CallResolver.Dispatch(site.targets(), site.handlers(), site.ambiguous(), site.branch(), site.empty(),
                site.gaveUp()), endpoint, memo);
    }

    private List<Match> matching(Gap gap, Endpoint endpoint, Map<MethodRef, Tri> memo) {
        return matching(gap.invocation(), summaries.dispatch(gap.invocation()), endpoint, memo);
    }

    private static List<Match> matching(Invocation invocation, CallResolver.Dispatch dispatch, Endpoint endpoint, Map<MethodRef, Tri> memo) {
        List<MethodRef> targets = dispatch.targets();
        List<MethodRef> handlers = dispatch.handlers();
        Optional<String> ambiguous = dispatch.ambiguous();
        boolean branch = dispatch.branch();
        Tri named = memo.computeIfAbsent(invocation.method(), endpoint::matches);
        List<MethodRef> candidates = new ArrayList<>(targets);
        int run = candidates.size();
        candidates.addAll(handlers);
        List<Match> matches = new ArrayList<>();
        Set<MethodRef> seen = new HashSet<>();
        if (dispatch.empty().isPresent()) {
            // Nothing fills the receiver (the dispatch lists no method), so the call runs none of the application's
            // methods: no target is a match. The method it names is one only as far as an object the scan doesn't read
            // (a library's) may fill the receiver: UNKNOWN, with the dispatch's reason.
            Tri through = named.and(dispatch.empty().get().named());
            if (through != Tri.FALSE) {
                matches.add(new Match(invocation.method(), through, false, Optional.of(dispatch.empty().get().why())));
            }
            return matches;
        }
        if (named != Tri.FALSE && !targets.contains(invocation.method())) {
            // The method the code names, not one it may run (an interface's): the call is surely a call of it, so its
            // row is as sure as the match, with no note. Where it is also one the call may run (a call on a concrete
            // class whose subclass is another candidate), it is labelled as that candidate, below: Lamp#shine runs
            // only where a Lamp object serves the call.
            matches.add(new Match(invocation.method(), named, false, Optional.empty()));
            seen.add(invocation.method());
        }
        for (int i = 0; i < candidates.size(); i++) {
            MethodRef candidate = candidates.get(i);
            Tri truth = memo.computeIfAbsent(candidate, endpoint::matches);
            if (truth == Tri.FALSE || !seen.add(candidate)) {
                continue;
            }
            // Only a choice among known candidates (an AMBIGUOUS note) is dropped where every candidate is this one method:
            // whichever serves the call, it is reached, so there is no branch to note. Another note (what the receiver
            // holds isn't known) says the list itself may be incomplete.
            Optional<String> reason = ambiguous.isPresent() && ambiguous.get().startsWith("AMBIGUOUS: ") && truth == Tri.TRUE
                    && candidates.stream().allMatch(candidate::equals) ? Optional.empty() : ambiguous;
            // An ambiguous call is a branch. Reaching one candidate is a flow that may happen, as through one branch of
            // an if: as sure as the endpoint's match, with the call's note.
            matches.add(new Match(candidate, reason.isPresent() && !branch ? truth.and(Tri.UNKNOWN) : truth, i >= run, reason));
        }
        if (dispatch.gaveUp().isPresent()) {
            // The class hierarchy gave up listing what the call runs. Each implementation it didn't list may run: one
            // the endpoint holds is a match, UNKNOWN, with the reason, so a source or sink naming an implementation
            // (not the method the call names) still gives a row rather than a complete empty answer.
            for (MethodRef candidate : dispatch.gaveUp().get().unlisted()) {
                Tri truth = memo.computeIfAbsent(candidate, endpoint::matches);
                if (truth != Tri.FALSE && seen.add(candidate)) {
                    matches.add(new Match(candidate, truth.and(Tri.UNKNOWN), false, Optional.of(dispatch.gaveUp().get().why())));
                }
            }
        }
        return matches;
    }

    private static List<JvmType> parameters(MethodRef method) {
        return JvmType.parameters(method.descriptor());
    }

    private static Location location(Site site) {
        return Location.code(site.method().owner().binaryName(), site.method().key().render(), site.line(), site.bci());
    }

    private static Source root(Source source) {
        return source instanceof Source.Path path ? path.root() : source;
    }

    /** Whether a value depends on its method's parameters or {@code this}, so its callers may say more. */
    private static boolean symbolic(Val value) {
        return value.sources().stream().map(FlowSearch::root).anyMatch(root -> root instanceof Source.Param || root instanceof Source.This);
    }

    // ---- One search ----

    /** An object a search is reading, and whether an object of the subject's class counts as holding it there. */
    private record Open(Val.Obj object, boolean holders) {
    }

    /** A subject's field found in a value: where, how, from what, and (with a source) which source it came out of. */
    private record Occurrence(String at, Kind kind, FieldRef field, String origin, MethodRef source, Tri truth, List<Note> notes, int group,
            boolean named, List<Site> route) {
        Occurrence {
            notes = List.copyOf(notes);
            route = List.copyOf(route);
        }
    }

    /**
     * Where a value came from, with a source: the source method (one a call names, or one it may run), whether it is
     * that result itself or computed from it, how sure, and the call's note where the method is one of several
     * candidates. {@code named}: matched as the method the call names (or a parameter), not one only among its targets.
     * Also the notes of calls the resolver says run nothing that the value passed through (UNKNOWN).
     */
    private record From(MethodRef method, Kind kind, Tri truth, List<Note> notes, boolean named, List<Site> route) {
        From {
            notes = List.copyOf(notes);
            route = List.copyOf(route);
        }

        From(MethodRef method, Kind kind, Tri truth, List<Note> notes, boolean named) {
            this(method, kind, truth, notes, named, List.of());
        }

        From derived(Kind seen) {
            return new From(method, seen, truth, notes, named, route);
        }

        /** This, out of the call at {@code site}, returned across {@code through}: the start of its route. */
        From from(Site site, List<Site> through) {
            List<Site> all = new ArrayList<>();
            all.add(site);
            all.addAll(through);
            return new From(method, kind, truth, notes, named, all);
        }

        /** This, through a call that runs nothing unless library code fills its receiver: UNKNOWN, with its note. */
        From through(Note note) {
            List<Note> all = new ArrayList<>(notes);
            if (!all.contains(note)) {
                all.add(note);
            }
            return new From(method, kind, truth.and(Tri.UNKNOWN), all, named, route);
        }

        /** Whether this is surer than {@code other}: TRUE where it is UNKNOWN, or no note where it has one. */
        boolean surer(Tri otherTruth, List<Note> otherNotes) {
            return truth == Tri.TRUE && otherTruth != Tri.TRUE || truth == otherTruth && notes.isEmpty() && !otherNotes.isEmpty();
        }
    }

    private final class Search {
        private final Subject subject;
        private final Optional<Endpoint> source;
        private final Optional<Parameters> parameters;
        /** Whether there is a source at all: then only what came from it counts. */
        private final boolean sourced;
        /** How many objects of one allocation site may be read one inside another on a path: {@code flowDepth}. */
        private final int flowDepth;
        private final Map<MethodRef, Tri> sources = new HashMap<>();
        private final Map<List<Object>, List<From>> called = new HashMap<>();
        private final Map<String, List<FieldRef>> held = new HashMap<>();
        private final Map<FieldRef, Tri> fields = new HashMap<>();
        private final Map<String, Tri> values = new HashMap<>();
        private final Map<List<Object>, Tri> entering = new HashMap<>();
        private final Set<Hit> hits = new TreeSet<>(Hit.ORDER);
        private final Map<String, Diagnostic> gaps = new TreeMap<>();
        private final Set<List<Object>> visited = new HashSet<>();

        Search(Subject subject, Optional<Endpoint> source, Optional<Parameters> parameters, int flowDepth) {
            if (flowDepth < 1) {
                throw new IllegalArgumentException("flowDepth is at least 1, not " + flowDepth);
            }
            this.subject = subject;
            this.source = source;
            this.parameters = parameters;
            this.sourced = source.isPresent() || parameters.isPresent();
            this.flowDepth = flowDepth;
        }

        /** A value to read, queued: the walk goes breadth first, a level of callers at a time, so shorter routes come first. */
        private record Pending(Exit exit, Val value, MethodRef in, int before, List<MethodRef> path, List<Site> down, Set<List<Object>> found) {
        }

        private final Deque<Pending> queue = new ArrayDeque<>();
        private boolean timedOut;

        /**
         * The hits, once every queued value is read. Where the statement's timeout stops the walk, the hits found so far
         * (shorter routes before longer ones), and the result says it timed out: never fewer rows than a shorter walk.
         */
        Result result() {
            try {
                while (!queue.isEmpty()) {
                    Pending next = queue.removeFirst();
                    read(next.exit(), next.value(), next.in(), next.before(), next.path(), next.down(), next.found());
                }
            } catch (dev.crain.bjteprobe.core.Cancellation.TimedOut stopped) {
                timedOut = true;
                queue.clear();
            }
            return new Result(List.copyOf(hits), List.copyOf(gaps.values()), timedOut);
        }

        /** Queues {@code value}, where it ends in {@code in}, for reading: the start of a chain. */
        void walk(Exit exit, Val value, MethodRef in, int before, List<MethodRef> path, Set<List<Object>> found) {
            queue.addLast(new Pending(exit, value, in, before, path, List.of(), found));
        }

        /**
         * Reads {@code value}, in {@code in}'s terms where it is at {@code before}, for the subject; then, if it still
         * depends on {@code in}'s parameters, follows it up through each caller. {@code found} are the places already
         * reported on this chain, so a caller doesn't report what its callee did.
         */
        private void read(Exit exit, Val value, MethodRef in, int before, List<MethodRef> path, List<Site> down, Set<List<Object>> found) {
            // A cancellation check at each step of a search, which is the search's alone, so a cancel leaves nothing
            // behind (a timeout keeps the hits found so far: see result).
            dev.crain.bjteprobe.core.Cancellation.check();
            Finder finder = new Finder(in, before);
            finder.visit(value, exit.slot(), Kind.DIRECT, exit.declared(), true);
            // A place is reported once on a chain (see chosen: with a source, also each source found only among a call's
            // targets).
            Map<List<Object>, List<Occurrence>> places = new LinkedHashMap<>();
            for (Occurrence occurrence : finder.occurrences) {
                if (!sourced || occurrence.source() != null) {
                    places.computeIfAbsent(Arrays.asList(occurrence.at(), occurrence.field()), key -> new ArrayList<>()).add(occurrence);
                }
            }
            places.forEach((place, at) -> {
                if (!found.add(place)) {
                    return;
                }
                for (Occurrence occurrence : chosen(at)) {
                    List<Note> notes = new ArrayList<>(occurrence.notes());
                    exit.reason().map(reason -> new Note(reason, exit.site())).filter(note -> !notes.contains(note)).ifPresent(notes::add);
                    exit.through().stream().filter(note -> !notes.contains(note)).forEach(notes::add);
                    Route route = route(occurrence.source(), occurrence.route(), path, down, exit);
                    hits.add(new Hit(sourced ? occurrence.source() : in, exit.end(), exit.param(), occurrence.at(), occurrence.kind(),
                            occurrence.field(), exit.site(), in, occurrence.origin(), exit.truth().and(occurrence.truth()), notes, route.calls(),
                            route.cycle()));
                }
            });
            for (Val.Cut cut : finder.cuts) {
                gap("FLOW_CUT " + exit.site().render() + " " + exit.slot() + " " + cut.reason(), Diagnostic.info("FLOW_CUT",
                        "The value at " + describe(exit) + " was cut (" + cut.reason() + "); the subject may be in it", exit.site()));
            }
            for (Val.Obj object : finder.deep) {
                gap("FLOW_CUT " + exit.site().render() + " " + exit.slot() + " " + nested(object), Diagnostic.info("FLOW_CUT",
                        "The value at " + describe(exit) + " was cut (" + nested(object) + "); the subject may be in it", exit.site()));
            }
            finder.unsolved.forEach(why -> gap(why.code() + " " + why.at().render(), why));
            if (!finder.residual) {
                return;
            }
            List<CallSite> up = callers.getOrDefault(in, List.of());
            // A call the class hierarchy gave up on may run this method too: followed up, UNKNOWN, with its reason.
            List<CallSite> unsure = unlisted.getOrDefault(in, List.of());
            if (up.isEmpty() && unsure.isEmpty()) {
                return;
            }
            for (CallSite caller : up) {
                lift(exit, value, caller, path, down, found);
            }
            for (CallSite caller : unsure) {
                lift(exit.through(new Note(caller.gaveUp().get().why(), location(caller.invocation().site()))), value, caller, path, down, found);
            }
        }

        /** A route, and the recursion cycle it left a loop of. */
        private record Route(List<Crossing> calls, List<MethodRef> cycle) {
        }

        /**
         * The calls a value crossed, source to sink: {@code up} (its source's call and the calls its result was returned
         * across, ending in the method it was found in), then the calls it was passed down through ({@code down}, from
         * the exit up, so reversed), then the exit's call. Where the route comes back to a method it was in (a recursion
         * cycle), it is read going round the cycle once: the calls inside the cycle are kept, and the methods between
         * are the route's cycle. Each call appears once: where the route crosses a call it crossed before (round the
         * cycle again), the loop since is left out.
         */
        private Route route(MethodRef source, List<Site> up, List<MethodRef> path, List<Site> down, Exit exit) {
            List<Crossing> calls = new ArrayList<>();
            // The methods the value is in after each call: a returned value is in the caller, a passed one in the callee.
            List<MethodRef> after = new ArrayList<>();
            MethodRef from = source;
            for (Site site : up) {
                calls.add(new Crossing(site, from));
                after.add(site.method());
                from = site.method();
            }
            for (int i = down.size() - 1; i >= 0; i--) {
                calls.add(new Crossing(down.get(i), path.get(i)));
                after.add(path.get(i));
            }
            exit.call().ifPresent(site -> {
                calls.add(new Crossing(site, exit.end()));
                after.add(null);
            });
            MethodRef first = up.isEmpty() ? path.getLast() : null;
            List<Crossing> kept = new ArrayList<>();
            // The method the value is in before the route's first call (where known), then after each kept call.
            List<MethodRef> visited = new ArrayList<>();
            int offset = first == null ? 0 : 1;
            if (first != null) {
                visited.add(first);
            }
            Set<MethodRef> cycle = new TreeSet<>();
            for (int i = 0; i < calls.size(); i++) {
                MethodRef method = after.get(i);
                int repeat = -1;
                for (int k = 0; k < kept.size() && repeat < 0; k++) {
                    if (kept.get(k).equals(calls.get(i))) {
                        repeat = k;
                    }
                }
                if (repeat >= 0) {
                    // Round the cycle again: the value is where it was after this call's first crossing.
                    while (kept.size() > repeat + 1) {
                        kept.removeLast();
                    }
                    while (visited.size() > offset + repeat + 1) {
                        visited.removeLast();
                    }
                    continue;
                }
                int seen = method == null ? -1 : visited.indexOf(method);
                if (seen >= 0) {
                    // Back in a method the route was in: round a recursion cycle, whose calls stay on the route.
                    cycle.addAll(visited.subList(seen, visited.size()));
                }
                kept.add(calls.get(i));
                if (method != null) {
                    visited.add(method);
                }
            }
            return new Route(kept, List.copyOf(cycle));
        }

        /**
         * Follows {@code value} up into {@code caller}, substituted. A method may come round again on the way up only
         * through recursion: from the second time, the value is followed as what it is made from ({@link Val.Opaque}
         * with its sources), which going round the cycle again rarely changes, so the walk meets a value it followed
         * before and ends; where it still changes, a fourth time isn't followed, and says so ({@code FLOW_CYCLE}).
         */
        private void lift(Exit exit, Val value, CallSite caller, List<MethodRef> path, List<Site> down, Set<List<Object>> found) {
            long round = path.stream().filter(caller.in()::equals).count();
            Val lifted = summaries.substitute(value, caller.invocation());
            if (round >= 3) {
                gap("FLOW_CYCLE " + caller.in().render(), Diagnostic.info("FLOW_CYCLE", "Stopped following values up through "
                        + caller.in().owner().simpleName() + "#" + caller.in().name() + ", which calls itself, after going round three times; "
                        + "a caller further round may pass the subject", Location.member(caller.in().owner().binaryName(), caller.in().key().render())));
                return;
            }
            if (round >= 1 && !(lifted instanceof Val.Param || lifted instanceof Val.This || lifted instanceof Val.Const)) {
                lifted = new Val.Opaque("passed round a cycle of calls through " + caller.in().owner().simpleName() + "#" + caller.in().name(),
                        lifted.sources());
            }
            // Keyed by the route so far too: two routes to one caller are two rows.
            if (visited.add(List.of(exit, caller.in(), caller.invocation().site(), lifted, down))) {
                List<MethodRef> up = new ArrayList<>(path);
                up.add(caller.in());
                List<Site> crossed = new ArrayList<>(down);
                crossed.add(caller.invocation().site());
                queue.addLast(new Pending(exit, lifted, caller.in(), caller.invocation().site().bci(), up, crossed, new HashSet<>(found)));
            }
        }

        /**
         * The occurrences reported at one place: the first group (one value read) with a named occurrence (the method a
         * call names, a parameter; without a source, every one); then each other source matched that way in a later
         * group, its first occurrence, where not already reported, so {@code a.get() + b.get()} with both named gives
         * both rows, not the first only; then, for each source found there only among a call's targets and not already
         * reported, its surest occurrence. So a branch that surely gives the source
         * ({@code c ? srcA.get() : src.get()}, source {@code SrcA#get}) keeps its sure row, and a source set's other
         * target found beside it gets its own. Without a source every occurrence is the same source, so only the first
         * group is reported.
         */
        private List<Occurrence> chosen(List<Occurrence> at) {
            Optional<Integer> first = at.stream().filter(Occurrence::named).map(Occurrence::group).findFirst();
            List<Occurrence> chosen = new ArrayList<>(at.stream().filter(occurrence -> first.isPresent() && occurrence.group() == first.get()).toList());
            for (Occurrence occurrence : at) {
                if (!occurrence.named() || occurrence.source() == null) {
                    continue;
                }
                int i = 0;
                while (i < chosen.size() && !(java.util.Objects.equals(chosen.get(i).source(), occurrence.source())
                        && chosen.get(i).route().equals(occurrence.route()))) {
                    i++;
                }
                if (i == chosen.size()) {
                    chosen.add(occurrence);
                } else if (chosen.get(i).truth() != Tri.TRUE && occurrence.truth() == Tri.TRUE
                        && chosen.stream().filter(other -> java.util.Objects.equals(other.source(), occurrence.source())
                                && other.route().equals(occurrence.route())).count() == 1) {
                    // The same source read surely in a later group (q.get() beside empty.get(), whose receiver
                    // nothing fills) keeps its sure row.
                    chosen.set(i, occurrence);
                }
            }
            Map<List<Object>, Occurrence> extra = new LinkedHashMap<>();
            for (Occurrence occurrence : at) {
                if (occurrence.named() || chosen.stream().anyMatch(other -> java.util.Objects.equals(other.source(), occurrence.source())
                        && other.route().equals(occurrence.route()))) {
                    continue;
                }
                List<Object> key = java.util.Arrays.asList(occurrence.source(), occurrence.route());
                Occurrence other = extra.get(key);
                if (other == null || new From(occurrence.source(), occurrence.kind(), occurrence.truth(), occurrence.notes(), false)
                        .surer(other.truth(), other.notes())) {
                    extra.put(key, occurrence);
                }
            }
            chosen.addAll(extra.values());
            return chosen;
        }

        /** Calls nothing follows, in {@code method} itself, given an object holding the subject: a flow may hide there. */
        void unmodelled(MethodRef method, Summaries.Analysis analysis, java.util.function.Predicate<Gap> isSink) {
            for (Gap gap : analysis.gaps()) {
                Invocation call = gap.invocation();
                if (!call.site().method().equals(method) || isSink.test(gap)) {
                    continue;
                }
                Finder finder = new Finder(method, call.site().bci());
                gap.invocation().receiver().ifPresent(receiver -> finder.visit(receiver, "receiver", Kind.DIRECT, Optional.empty(), true));
                List<Val> args = gap.invocation().args();
                for (int i = 0; i < args.size(); i++) {
                    finder.visit(args.get(i), "arg" + i, Kind.DIRECT, Optional.empty(), true);
                }
                Optional<Occurrence> inside = finder.occurrences.stream()
                        .filter(occurrence -> !sourced || occurrence.source() != null)
                        .filter(occurrence -> occurrence.at().indexOf('.') >= 0 || occurrence.at().indexOf('[') >= 0).findFirst();
                if (inside.isPresent()) {
                    gap("FLOW_UNMODELLED " + call.site().render(), Diagnostic.info("FLOW_UNMODELLED", call.method().owner().simpleName() + "#"
                            + call.method().name() + " is given " + inside.get().origin() + ", which " + (inside.get().field() == null ? "is or holds the subject"
                            : "holds " + describe(inside.get().field()))
                            + ", and nothing says what it does with it", location(call.site())));
                }
                for (Val.Obj object : finder.deep) {
                    gap("FLOW_CUT " + call.site().render() + " " + nested(object), Diagnostic.info("FLOW_CUT", "What " + call.method().owner().simpleName()
                            + "#" + call.method().name() + " is given was cut (" + nested(object) + "), and nothing says what it does with it; "
                            + "the subject may be in it", location(call.site())));
                }
            }
        }

        private void gap(String key, Diagnostic diagnostic) {
            gaps.putIfAbsent(key, diagnostic);
        }

        /** Why an object wasn't read: objects of its allocation site nest too deeply on the path to it, past the setting. */
        private String nested(Val.Obj object) {
            return "objects made at " + object.site().render() + " nest more than flowDepth " + flowDepth + " deep";
        }

        private String describe(Exit exit) {
            String method = exit.end().owner().simpleName() + "#" + exit.end().name();
            return exit.param() >= 0 ? method + "'s parameter " + exit.param() : exit.slot().equals("return") ? method + "'s return"
                    : exit.slot() + " in " + method;
        }

        private String describe(FieldRef field) {
            return field == null ? "the subject itself" : field.owner().simpleName() + "." + field.name();
        }

        /** Whether a value entering {@code method} by parameter {@code index} is a source's. */
        private Tri entering(MethodRef method, int index) {
            return parameters.map(endpoint -> entering.computeIfAbsent(List.of(method, index), key -> endpoint.matches(method, index)))
                    .orElse(Tri.FALSE);
        }

        private Tri wholeValue(TypeName type) {
            return values.computeIfAbsent(type.binaryName(), name -> subject.value(type));
        }

        /**
         * The sources a call's value came out of: each method of the call the source holds, as a sink is matched, not
         * only the method the call names: one the call may run is a source with the labels it has alone,
         * {@code [AMBIGUOUS]} where it is one of several. A call this search doesn't index (none of its code is given
         * here) is matched by the method it names alone.
         */
        private List<From> called(MethodRef named, Site site) {
            if (source.isEmpty()) {
                return List.of();
            }
            return called.computeIfAbsent(List.of(named, site), key -> {
                Optional<CallSite> call = bySite.getOrDefault(site, List.of()).stream()
                        .filter(candidate -> candidate.invocation().method().equals(named)).findFirst();
                Tri alone = call.isPresent() ? Tri.FALSE : sources.computeIfAbsent(named, source.get()::matches);
                List<Match> matches = call.isPresent() ? matching(call.get(), source.get(), sources)
                        : alone == Tri.FALSE ? List.of() : List.of(new Match(named, alone, false, Optional.empty()));
                Location at = location(site);
                return matches.stream().map(match -> new From(match.method(), Kind.DIRECT, match.truth(),
                        match.reason().map(reason -> List.of(new Note(reason, at))).orElse(List.of()), match.method().equals(named))).toList();
            });
        }

        /**
         * Where a value comes out of a call the resolver says runs nothing ({@link CallSite#empty}), that call's
         * note: anything computed by it exists only if an object the scan doesn't read fills the receiver.
         */
        private Optional<Note> empty(MethodRef named, Site site) {
            return bySite.getOrDefault(site, List.of()).stream().filter(candidate -> candidate.invocation().method().equals(named))
                    .findFirst().flatMap(CallSite::empty).map(empty -> new Note(empty.why(), location(site)));
        }

        private Tri subjectField(FieldRef field) {
            return fields.computeIfAbsent(field, subject::field);
        }

        private List<FieldRef> heldBy(JvmType type) {
            return type instanceof JvmType.Reference reference
                    ? held.computeIfAbsent(reference.name().binaryName(), name -> subject.heldBy(reference.name()))
                    : List.of();
        }

        /**
         * A value searched for the subject, in one method's terms, at one place in it ({@code before}, a bci).
         *
         * <p>Objects are read through the heap (what their constructor and this method stored in them), which may lead
         * back to an object being read: an owner's pet's owner. The walk keeps the objects it is inside
         * ({@link #open}), and doesn't read one again inside itself: everything in it is already being reported at the
         * shorter place, so a cycle cuts nothing. An object built from another of its own allocation site with new
         * values each time (a tree a constructor builds) never repeats; past {@code flowDepth} objects of one site on
         * the path (the setting, {@link #FLOW_DEPTH} by default), the walk stops there and says so ({@link #deep}). One
         * visited set per value read would report an object reachable two ways at one place only; keying on the
         * allocation site alone would also stop at a smaller object of the same site.
         */
        private final class Finder {
            private final MethodRef in;
            private final int before;
            private final List<Occurrence> occurrences = new ArrayList<>();
            private final List<Val.Cut> cuts = new ArrayList<>();
            /**
             * The objects being read, one inside another, by allocation site, each with whether holders count there: an
             * object met again inside itself isn't read again. Values are compared only against open objects of their own
             * site, so an object graph with no repeated site costs no comparison.
             */
            private final Map<Site, List<Open>> open = new HashMap<>();
            /** Objects not read because their allocation site nests too deeply: the subject may be inside. */
            private final Set<Val.Obj> deep = new LinkedHashSet<>();
            /**
             * Why calls the value is returned by, inside a recursion cycle, have no summary: the subject, or a source's
             * result, may come out of one.
             */
            private final Set<Diagnostic> unsolved = new LinkedHashSet<>();
            private boolean residual;
            /** Occurrences of one value read: a place's occurrences of one group are each reported there. */
            private int groups;
            /**
             * The notes of the calls the resolver says run nothing that the value being read is an input of: what
             * is found inside comes out only if a library's object fills the receiver, UNKNOWN.
             */
            private final Deque<Note> through = new ArrayDeque<>();

            Finder(MethodRef in, int before) {
                this.in = in;
                this.before = before;
            }

            /**
             * @param declared the slot's declared type, for a value whose own type says less ({@code Object}: a list's
             *                 element, say)
             * @param holders  whether an object of the subject's class counts: not when only one of its other fields
             *                 is read from it
             */
            void visit(Val value, String at, Kind kind, Optional<JvmType> declared, boolean holders) {
                if (value instanceof Val.Call call) {
                    summaries.unanswered(call.site()).ifPresent(unsolved::add);
                }
                Optional<Note> empty = value instanceof Val.Call call ? empty(call.method(), call.site()) : Optional.empty();
                empty.ifPresent(through::push);
                try {
                    read(value, at, kind, declared, holders);
                } finally {
                    empty.ifPresent(note -> through.pop());
                }
            }

            private void read(Val value, String at, Kind kind, Optional<JvmType> declared, boolean holders) {
                Optional<JvmType> type = type(value);
                if (holders && type.isPresent()) {
                    if (type.get().equals(JvmType.of(TypeName.OBJECT)) && declared.isPresent()) {
                        type = declared;
                    }
                    List<FieldRef> inside = heldBy(type.get());
                    if (!inside.isEmpty()) {
                        for (FieldRef field : inside) {
                            occurrence(at + "." + field.name(), kind, field, value, Tri.TRUE);
                        }
                        if (!(value instanceof Val.Obj)) {
                            return;
                        }
                    }
                    Tri whole = type.get() instanceof JvmType.Reference reference ? wholeValue(reference.name()) : Tri.FALSE;
                    if (whole != Tri.FALSE) {
                        occurrence(at, kind, null, value, whole);
                        if (!(value instanceof Val.Obj)) {
                            return;
                        }
                    }
                    if (value instanceof Val.Call call) {
                        elements(call, at, kind);
                    }
                }
                switch (value) {
                    case Val.Field read -> {
                        Tri matches = subjectField(read.field());
                        if (matches != Tri.FALSE) {
                            occurrence(at, kind, read.field(), read.base(), matches);
                        } else {
                            visit(read.base(), at, Kind.DERIVED, Optional.empty(), false);
                            if (symbolic(read.base())) {
                                residual = true;
                            }
                        }
                    }
                    case Val.Obj object -> object(object, at, kind, holders);
                    case Val.Call call -> {
                        call.receiver().ifPresent(receiver -> visit(receiver, at, Kind.DERIVED, Optional.empty(), holders));
                        call.args().forEach(arg -> visit(arg, at, Kind.DERIVED, Optional.empty(), holders));
                    }
                    case Val.Concat concat -> concat.parts().forEach(part -> {
                        if (part instanceof Val.Concat.Value part1) {
                            visit(part1.value(), at, Kind.DERIVED, Optional.empty(), holders);
                        }
                    });
                    case Val.Container container -> {
                        container.element().ifPresent(element -> visit(element, at + "[]", kind, Optional.empty(), holders));
                        container.key().ifPresent(key -> visit(key, at + "[key]", kind, Optional.empty(), holders));
                    }
                    case Val.ArrayOf array -> {
                        array.elements().values().forEach(element -> visit(element, at + "[]", kind, Optional.empty(), holders));
                        array.anyIndex().ifPresent(element -> visit(element, at + "[]", kind, Optional.empty(), holders));
                    }
                    case Val.OneOf oneOf -> oneOf.options().forEach(option -> visit(option, at, kind, declared, holders));
                    case Val.Fn fn -> fn.captured().forEach(captured -> visit(captured, at, Kind.DERIVED, Optional.empty(), holders));
                    case Val.Opaque opaque -> sources(opaque.sources(), at, Kind.DERIVED);
                    // A domain's value is computed from its sources, as an opaque one is: dataflow doesn't read it.
                    case Val.Domain domain -> sources(domain.sources(), at, Kind.DERIVED);
                    case Val.Cut cut -> {
                        sources(cut.sources(), at, Kind.CUT);
                        if (!cut.sources().isEmpty()) {
                            cuts.add(cut);
                        }
                    }
                    case Val.Param ignored -> residual = true;
                    case Val.This ignored -> residual = true;
                    case Val.Static ignored -> {
                    }
                    case Val.Const ignored -> {
                    }
                    case Val.ClassLit ignored -> {
                    }
                }
            }

            /**
             * An object: where it holds the subject, field by field, from its constructor and what this method stored in
             * it. Not again inside itself, and not past {@code flowDepth} objects of its allocation site on the path (see
             * {@link Finder}).
             */
            private void object(Val.Obj object, String at, Kind kind, boolean holders) {
                List<Open> same = open.computeIfAbsent(object.site(), site -> new ArrayList<>());
                for (Open inside : same) {
                    if (inside.holders() == holders && inside.object().equals(object)) {
                        return;
                    }
                }
                if (same.size() >= flowDepth) {
                    deep.add(object);
                    return;
                }
                same.add(new Open(object, holders));
                try {
                    read(object, at, kind, holders);
                } finally {
                    same.removeLast();
                }
            }

            private void read(Val.Obj object, String at, Kind kind, boolean holders) {
                Set<String> subjectFields = new HashSet<>();
                heldBy(JvmType.of(object.type())).forEach(field -> subjectFields.add(field.name()));
                Map<String, Val> stored = new LinkedHashMap<>();
                Map<String, Optional<JvmType>> types = new HashMap<>();
                summaries.fields(object).forEach((field, value) -> {
                    stored.merge(field.name(), value, Dataflow::merge);
                    types.put(field.name(), Optional.of(field.type()));
                });
                Summaries.Analysis analysis = analyses.get(in);
                if (object.site().method().equals(in) && analysis != null) {
                    for (FieldWrite write : analysis.flow().writes()) {
                        if (write.base().orElse(null) instanceof Val.Obj base && base.site().equals(object.site())
                                && write.site().method().equals(in) && write.site().bci() < before) {
                            stored.merge(write.field().name(), write.value(), Dataflow::merge);
                            types.putIfAbsent(write.field().name(), Optional.of(write.field().type()));
                        }
                    }
                }
                if (stored.isEmpty()) {
                    object.args().forEach(arg -> visit(arg, at, Kind.DERIVED, Optional.empty(), holders));
                    return;
                }
                stored.forEach((name, value) -> {
                    if (!(holders && subjectFields.contains(name))) {
                        visit(value, at + "." + name, kind, types.getOrDefault(name, Optional.empty()), holders);
                    }
                });
            }

            /** What only a value's sources say: a path through the subject's field is a flow of it. */
            private void sources(Set<Source> sources, String at, Kind kind) {
                for (Source item : sources) {
                    Source root = root(item);
                    if (root instanceof Source.Param || root instanceof Source.This) {
                        residual = true;
                    }
                    if (root instanceof Source.Result result) {
                        summaries.unanswered(result.site()).ifPresent(unsolved::add);
                    }
                    if (item instanceof Source.Path path) {
                        for (int i = 0; i < path.fields().size(); i++) {
                            Tri matches = subjectField(path.fields().get(i));
                            if (matches != Tri.FALSE) {
                                Kind seen = path.cut() && i == path.fields().size() - 1 ? Kind.CUT : kind;
                                occurrence(at, seen, path.fields().get(i), path, i, matches);
                                break;
                            }
                        }
                    }
                }
            }

            private void occurrence(String at, Kind kind, FieldRef field, Val base, Tri truth) {
                String origin = Val.path(base).map(Source::render).orElseGet(base::render);
                List<Note> notes = notes(base);
                if (!notes.isEmpty()) {
                    truth = truth.and(Tri.UNKNOWN);
                }
                if (!sourced) {
                    occurrences.add(new Occurrence(at, kind, field, origin, null, truth, notes, ++groups, true, List.of()));
                    return;
                }
                List<From> from = sourced(base);
                if (from.isEmpty()) {
                    if (symbolic(base)) {
                        residual = true;
                    }
                    return;
                }
                // A value entering by a listed parameter is as sure as that parameter's listing.
                Tri sure = base instanceof Val.Param param ? truth.and(entering(in, param.index())) : truth;
                int group = ++groups;
                for (From one : from) {
                    Kind seen = kind.compareTo(one.kind()) >= 0 ? kind : one.kind();
                    occurrences.add(new Occurrence(at, seen, field, origin, one.method(), sure.and(one.truth()), joined(notes, one.notes()), group,
                            one.named(), one.route()));
                }
            }

            private void occurrence(String at, Kind kind, FieldRef field, Source.Path path, int depth, Tri truth) {
                String origin = depth == 0 ? path.root().render() : new Source.Path(path.root(), path.fields().subList(0, depth), false).render();
                List<Note> notes = new ArrayList<>(through);
                if (path.root() instanceof Source.Result result) {
                    empty(result.method(), result.site()).filter(note -> !notes.contains(note)).ifPresent(notes::add);
                }
                if (!notes.isEmpty()) {
                    truth = truth.and(Tri.UNKNOWN);
                }
                if (!sourced) {
                    occurrences.add(new Occurrence(at, kind, field, origin, null, truth, notes, ++groups, true, List.of()));
                    return;
                }
                List<From> from = sourceOf(path.root());
                int group = ++groups;
                for (From one : from) {
                    occurrences.add(new Occurrence(at, kind, field, origin, one.method(), truth.and(one.truth()), joined(notes, one.notes()), group,
                            one.named(), one.route()));
                }
            }

            /**
             * The notes of the calls that make nothing run that a value found in {@code base} comes out of: those being
             * read around it ({@link #through}), and the one {@code base} (or what its fields are read from) is.
             */
            private List<Note> notes(Val base) {
                List<Note> notes = new ArrayList<>(through);
                Val inner = base;
                int guard = 0;
                while (inner instanceof Val.Field read && guard++ < 64) {
                    inner = read.base();
                }
                if (inner instanceof Val.Call call) {
                    empty(call.method(), call.site()).filter(note -> !notes.contains(note)).ifPresent(notes::add);
                }
                return notes;
            }

            private static List<Note> joined(List<Note> first, List<Note> then) {
                if (first.isEmpty()) {
                    return then;
                }
                List<Note> all = new ArrayList<>(then);
                first.stream().filter(note -> !all.contains(note)).forEach(all::add);
                return all;
            }

            /**
             * The sources a value came out of, if one did: those of the first part that did (one call's, each a source of
             * its own where the call may run several), each with whether it is that result itself or computed from it.
             */
            private List<From> sourced(Val value) {
                return switch (value) {
                    case Val.Param param -> entering(in, param.index()) != Tri.FALSE
                            ? List.of(new From(in, Kind.DIRECT, Tri.TRUE, List.of(), true)) : List.of();
                    case Val.Concat concat -> first(concat.parts().stream().filter(Val.Concat.Value.class::isInstance)
                            .map(part -> sourced(((Val.Concat.Value) part).value())), Optional.of(Kind.DERIVED));
                    case Val.Call call -> {
                        List<From> called = called(call.method(), call.site()).stream().map(one -> one.from(call.site(), call.through())).toList();
                        if (!called.isEmpty()) {
                            yield called;
                        }
                        // m1(id).secret, m1 in a cycle not solved: the source's result may be what it returned.
                        summaries.unanswered(call.site()).ifPresent(unsolved::add);
                        List<Val> inputs = new ArrayList<>();
                        call.receiver().ifPresent(inputs::add);
                        inputs.addAll(call.args());
                        List<From> derived = first(inputs.stream().map(this::sourced), Optional.of(Kind.DERIVED));
                        // Computed by a call that runs nothing unless a library's object fills its receiver.
                        Optional<Note> empty = empty(call.method(), call.site());
                        yield empty.isEmpty() ? derived : derived.stream().map(one -> one.through(empty.get())).toList();
                    }
                    case Val.Field read -> sourced(read.base());
                    case Val.Container container -> first(java.util.stream.Stream.of(container.element(), container.key())
                            .flatMap(Optional::stream).map(this::sourced), Optional.empty());
                    case Val.OneOf oneOf -> first(oneOf.options().stream().map(this::sourced), Optional.empty());
                    case Val.Opaque opaque -> first(opaque.sources().stream().map(item -> sourceOf(root(item))), Optional.of(Kind.DERIVED));
                    case Val.Cut cut -> first(cut.sources().stream().map(item -> sourceOf(root(item))), Optional.of(Kind.CUT));
                    default -> List.of();
                };
            }

            /**
             * The sources of a value's parts, each one {@code kind} where given: the first part's with a named source
             * (the method a call names, a parameter); then each source found in a part only among a call's targets, the
             * surest of each, where not already there.
             */
            private static List<From> first(java.util.stream.Stream<List<From>> lists, Optional<Kind> kind) {
                List<List<From>> parts = lists.filter(list -> !list.isEmpty()).toList();
                List<From> chosen = new ArrayList<>(parts.stream().filter(list -> list.stream().anyMatch(From::named)).findFirst().orElse(List.of()));
                // A later part's named source, where it is another method, is kept too: a.get() + b.get() with both
                // named gives both, not the first only.
                for (List<From> part : parts) {
                    for (From one : part) {
                        if (!one.named()) {
                            continue;
                        }
                        int i = 0;
                        while (i < chosen.size() && !(chosen.get(i).method().equals(one.method()) && chosen.get(i).route().equals(one.route()))) {
                            i++;
                        }
                        if (i == chosen.size()) {
                            chosen.add(one);
                        } else if (chosen.get(i).truth() != Tri.TRUE && one.truth() == Tri.TRUE) {
                            // The same source surely in a later part keeps its sure row.
                            chosen.set(i, one);
                        }
                    }
                }
                int fixed = chosen.size();
                for (List<From> part : parts) {
                    for (From one : part) {
                        if (one.named()) {
                            continue;
                        }
                        int i = 0;
                        while (i < chosen.size() && !(chosen.get(i).method().equals(one.method()) && chosen.get(i).route().equals(one.route()))) {
                            i++;
                        }
                        if (i == chosen.size()) {
                            chosen.add(one);
                        } else if (i >= fixed && one.surer(chosen.get(i).truth(), chosen.get(i).notes())) {
                            chosen.set(i, one);
                        }
                    }
                }
                return kind.isEmpty() ? chosen : chosen.stream().map(one -> one.derived(kind.get())).toList();
            }

            private List<From> sourceOf(Source root) {
                if (root instanceof Source.Param param) {
                    return entering(in, param.index()) != Tri.FALSE ? List.of(new From(in, Kind.DIRECT, Tri.TRUE, List.of(), true)) : List.of();
                }
                if (!(root instanceof Source.Result result)) {
                    return List.of();
                }
                List<From> called = called(result.method(), result.site()).stream()
                        .map(one -> one.from(result.site(), result.through())).toList();
                if (called.isEmpty()) {
                    summaries.unanswered(result.site()).ifPresent(unsolved::add);
                }
                return called;
            }

            /**
             * A call's result whose declared type's arguments hold the subject ({@code List<Order>}, {@code Optional<Order>},
             * {@code CompletableFuture<Order>}): its elements, {@code at[]}, where the call itself says no more (its
             * method isn't analysed).
             */
            private void elements(Val.Call call, String at, Kind kind) {
                Optional<GenericType> generic = summaries.genericReturnType(call.method());
                if (generic.isEmpty() || !(generic.get() instanceof GenericType.Declared declared)) {
                    return;
                }
                for (GenericType argument : declared.arguments()) {
                    GenericType bound = argument instanceof GenericType.Wildcard wildcard && wildcard.bound() == GenericType.Wildcard.Bound.EXTENDS
                            ? wildcard.type().orElse(argument) : argument;
                    if (bound instanceof GenericType.Declared element) {
                        for (FieldRef field : heldBy(JvmType.of(element.name()))) {
                            occurrence(at + "[]." + field.name(), kind, field, call, Tri.TRUE);
                        }
                        Tri whole = wholeValue(element.name());
                        if (whole != Tri.FALSE) {
                            occurrence(at + "[]", kind, null, call, whole);
                        }
                    }
                }
            }

            /** A value's static type, where the value says: a parameter's, a field's, a call's return, an allocation's. */
            private Optional<JvmType> type(Val value) {
                return switch (value) {
                    case Val.Param param -> {
                        List<JvmType> declared = parameters(in);
                        yield param.index() < declared.size() ? Optional.of(declared.get(param.index())) : Optional.empty();
                    }
                    case Val.This ignored -> Optional.of(JvmType.of(in.owner()));
                    case Val.Field read -> Optional.of(read.field().type());
                    case Val.Static read -> Optional.of(read.field().type());
                    case Val.Call call -> Optional.of(JvmType.returnType(call.method().descriptor()));
                    case Val.Obj object -> Optional.of(JvmType.of(object.type()));
                    default -> Optional.empty();
                };
            }
        }
    }
}
