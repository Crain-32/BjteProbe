package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.Body;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Interprocedural dataflow by summaries. A call is answered, in order, by a {@link MethodModel}; by the
 * {@link Summary} of each method the {@link CallResolver} says it may run (computed on demand, with the callee's
 * parameters symbolic); or not at all, leaving {@link Val.Call}. A summary's writes to its parameters' objects become
 * the caller's writes, so what a callee stores in an object its caller built is not lost.
 *
 * <p><b>One recursion cycle at a time.</b> Summaries are computed leaves first: a summary is computed after those of
 * the methods it calls, found on demand by Tarjan's algorithm over the calls the summaries follow. Methods that call
 * each other (a strongly connected component) are solved together: from no summary for any of them, each is
 * computed in turn, in a fixed order, with calls among them answered by the others' current summaries, until no
 * summary changes. After {@link #WIDEN_AFTER} rounds a call inside the cycle answers with what the callee's summary
 * returns made {@link Val.Opaque}, keeping its sources, so the values stop growing; a cycle that still hasn't settled
 * after {@link #MAX_ROUNDS} rounds leaves the calls inside it unanswered ({@link Gap}s), with a {@code SUMMARY_CYCLE}
 * diagnostic. A summary is then the same whichever method was asked first. A chain of calls of any length is read
 * through: {@link #MAX_NESTING} bounds only how many summaries are computed one inside another on the stack, and a
 * recursion cycle longer than that leaves its calls past the bound unanswered, with a {@code SUMMARY_DEPTH}
 * diagnostic. How long a statement may take is its {@code timeout}'s to say.
 *
 * <p><b>The cache.</b> A summary is kept under a {@link Key} (the method and a {@link Context}) once its cycle is
 * solved, and reused everywhere.
 *
 * <p><b>Completeness.</b> A call no model or summary answers is a {@link Gap}: its result is a {@link Val.Call}, and
 * what it did with what it was given is unseen. A summary keeps the gaps of
 * its body that were given its caller's values, and those of the summaries it used ({@link Summary#complete()});
 * {@link #analysis} gives a top-level body's, so {@link FlowSearch} can tell "no flow" from "maybe hidden". Not
 * thread-safe.
 */
public final class Summaries implements Calls, MethodModel.Context {
    /**
     * {@code summarize}: which methods get summaries; by default, application code. {@code visible}: methods a call that
     * may run one of stays a {@link Val.Call}, unanswered, whichever other methods it may run (a flow's source among
     * a call's targets); none by default.
     */
    public record Options(int maxTargets, Optional<Predicate<MethodRef>> summarize, Optional<Predicate<MethodRef>> visible,
            Optional<Predicate<MethodRef>> tracked) {
        public static final Options DEFAULTS = new Options(4, Optional.empty(), Optional.empty(), Optional.empty());

        public Options summarizing(Predicate<MethodRef> which) {
            return new Options(maxTargets, Optional.of(which), visible, tracked);
        }

        /** Calls that may run one of {@code which} stay visible as calls. */
        public Options keepingCallsOf(Predicate<MethodRef> which) {
            return new Options(maxTargets, summarize, Optional.of(which), tracked);
        }

        /**
         * The results of calls naming one of {@code which} (a flow's sources) record each call they are returned across
         * ({@link Val.Call#through}): the route a flow reports.
         */
        public Options tracking(Predicate<MethodRef> which) {
            return new Options(maxTargets, summarize, visible, Optional.of(which));
        }
    }

    /**
     * What a caller knows about a call that its summary may use. Empty: summaries are context-insensitive, with every
     * parameter symbolic. The cache is keyed by it so that summaries can be made specific to constant arguments (such as
     * Kotlin {@code $default} masks).
     */
    public record Context() {
        public static final Context NONE = new Context();
    }

    /** What the cache keeps a summary under. */
    public record Key(MethodRef method, Context context) {
    }

    /**
     * A method analysed as the top level: its flow; the calls it made by applying a function (a lambda or method
     * reference a model ran, such as {@code stream.map(Mapper::of)}), which its flow's calls don't list, with the last
     * pass's values; and the calls it and the summaries it used didn't follow ({@link Gap}s), its own with its own
     * values.
     */
    public record Analysis(Flow flow, List<Invocation> applied, List<Gap> gaps) {
        public Analysis {
            applied = List.copyOf(applied);
            gaps = List.copyOf(gaps);
        }
    }

    /** Rounds a cycle is solved in before calls inside it answer with opaque values. */
    static final int WIDEN_AFTER = 4;
    /** Rounds after which a cycle that hasn't settled leaves the calls inside it unanswered. */
    static final int MAX_ROUNDS = 12;

    /**
     * A body being analysed: the top level (no method) or a summary being computed. It collects the calls it didn't
     * follow and (at the top level) the functions it applied, both by call site, so the fixpoint's last pass wins.
     */
    private static final class Frame {
        private final MethodRef method;
        private final Map<List<Object>, Gap> gaps = new LinkedHashMap<>();
        private final Map<List<Object>, Invocation> applied = new LinkedHashMap<>();

        Frame(MethodRef method) {
            this.method = method;
        }

        boolean top() {
            return method == null;
        }
    }

    /**
     * A cycle being solved: its methods, the round it is in, and the methods found during a round to call back into it
     * from outside (they belong to it, so it is solved again with them).
     */
    private static final class Cycle {
        private final Set<MethodRef> members;
        private final Set<MethodRef> joining = new TreeSet<>();
        private int round;
        /** This round leaves calls inside the cycle unanswered: it didn't settle. */
        private boolean unanswered;
        /** Found to call back into a cycle solved around it, which it joins: solving it alone is pointless. */
        private boolean abandoned;

        Cycle(Set<MethodRef> members) {
            this.members = new TreeSet<>(members);
        }
    }

    private final CodeIndex index;
    private final CallResolver resolver;
    private final MethodModels models;
    private final Options options;
    private final Predicate<MethodRef> summarize;
    private final Map<Key, Optional<Summary>> cache = new HashMap<>();
    private final Deque<Frame> frames = new ArrayDeque<>();
    /** Tarjan's state over the summaries being computed: each one's place in the search and the lowest it reaches. */
    private final Map<MethodRef, Integer> order = new HashMap<>();
    private final Map<MethodRef, Integer> low = new HashMap<>();
    private final Deque<MethodRef> pending = new ArrayDeque<>();
    /** Methods whose summary a call reached while it was being computed: they call themselves, through others or not. */
    private final Set<MethodRef> recursive = new HashSet<>();
    private int counter;
    /** The summaries of methods not yet final: computed so far in their search, or in their cycle's current round. */
    private final Map<MethodRef, Optional<Summary>> current = new HashMap<>();
    /** The cycles being solved, innermost last. */
    private final Deque<Cycle> cycles = new ArrayDeque<>();
    private final Set<Diagnostic> diagnostics = new LinkedHashSet<>();
    /**
     * Methods of a recursion cycle calls to which were left unanswered, with why ({@code SUMMARY_CYCLE},
     * {@code SUMMARY_DEPTH}).
     */
    private final Map<MethodRef, Diagnostic> cut = new HashMap<>();
    /** The calls left unanswered so ({@link #unanswered(Site)}). */
    private final Map<Site, Diagnostic> cutCalls = new HashMap<>();
    /** {@link #genericReturnType}'s answers, by the method a call names: a function of it and the class index alone. */
    private final Map<MethodRef, Optional<GenericType>> genericReturnTypes = new java.util.concurrent.ConcurrentHashMap<>();

    public Summaries(CodeIndex index, CallResolver resolver, List<MethodModel> models, Options options) {
        this.index = index;
        this.resolver = resolver;
        this.models = new MethodModels(models);
        this.options = options;
        this.summarize = options.summarize().orElse(method -> index.origin(method.owner()) == Origin.APPLICATION);
    }

    /** Class hierarchy analysis and the JDK models, with default bounds. */
    public static Summaries of(CodeIndex index) {
        return new Summaries(index, new ChaResolver(index, Options.DEFAULTS.maxTargets()), JdkModels.all(), Options.DEFAULTS);
    }

    /**
     * The generic return type of the method a call names, where a class file declares one ({@code List<Order>}): found
     * up the hierarchy from the class the call names, with the declaring class's type variables bound as that class
     * binds them (a {@code findAll()} declared {@code List<T>} in an interface {@code Store<T, K>} is a
     * {@code List<Order>} called on an {@code OrderStore extends Store<Order, Long>}).
     *
     * <p>Memoised per method for this instance's life: it depends only on the method and the class index, and a flow
     * walk asks it for every call value it visits.
     */
    public Optional<GenericType> genericReturnType(MethodRef method) {
        return genericReturnTypes.computeIfAbsent(method, this::resolveGenericReturnType);
    }

    private Optional<GenericType> resolveGenericReturnType(MethodRef method) {
        Optional<MethodInfo> declared = index.hierarchy().resolve(method.owner(), method.key());
        if (declared.isEmpty() || declared.get().genericReturnType().isEmpty()) {
            return Optional.empty();
        }
        GenericType type = declared.get().genericReturnType().get();
        TypeName owner = declared.get().ref().owner();
        if (owner.equals(method.owner())) {
            return Optional.of(type);
        }
        Optional<TypeInfo> info = index.type(owner);
        Optional<List<GenericType>> arguments = index.hierarchy().typeArguments(method.owner(), owner);
        if (info.isEmpty() || arguments.isEmpty()) {
            return Optional.of(type);
        }
        Map<String, GenericType> bindings = new HashMap<>();
        List<GenericType.Parameter> parameters = info.get().typeParameters();
        for (int i = 0; i < parameters.size() && i < arguments.get().size(); i++) {
            bindings.put(parameters.get(i).name(), arguments.get().get(i));
        }
        return Optional.of(type.substitute(bindings));
    }

    public Options options() {
        return options;
    }

    /** Whether calls to {@code method} are answered by its summary. */
    public boolean summarizes(MethodRef method) {
        return summarize.test(method);
    }

    /** {@code body} analysed with its calls answered by models and summaries, as the top level (no summary above it). */
    public Flow analyze(Body body) {
        frames.push(new Frame(null));
        try {
            return Dataflow.analyze(body, Dataflow.entryValues(body), this);
        } finally {
            frames.pop();
        }
    }

    public Optional<Flow> analyze(MethodRef method) {
        return index.body(method).filter(body -> !body.blocks().isEmpty()).map(this::analyze);
    }

    /** {@code method} analysed as the top level, with the functions it applied and the calls it didn't follow. */
    public Optional<Analysis> analysis(MethodRef method) {
        Optional<Body> body = index.body(method).filter(found -> !found.blocks().isEmpty());
        if (body.isEmpty()) {
            return Optional.empty();
        }
        Frame root = new Frame(null);
        frames.push(root);
        try {
            Flow flow = Dataflow.analyze(body.get(), Dataflow.entryValues(body.get()), this);
            return Optional.of(new Analysis(flow, List.copyOf(root.applied.values()), List.copyOf(root.gaps.values())));
        } finally {
            frames.pop();
        }
    }

    /** The methods a call may run, as the resolver says (empty: unknown). */
    public List<MethodRef> targets(Invocation invocation) {
        return resolver.targets(invocation);
    }

    /** What a call reaches, as the resolver says: its targets, a dispatcher's handlers, and whether they are ambiguous. */
    public CallResolver.Dispatch dispatch(Invocation invocation) {
        return resolver.dispatch(invocation);
    }

    @Override
    public boolean modelled(Invocation invocation) {
        if (models.find(invocation, index.hierarchy()).isEmpty()) {
            return false;
        }
        Runs runs = runs(invocation);
        return runs == null || runs.library();
    }

    /** Whether a model or a summary answers the call, so the values it is given stay in analysed code. */
    public boolean answers(Invocation invocation) {
        return models.find(invocation, index.hierarchy()).isPresent()
                || !kept(invocation) && resolver.targets(invocation).stream().anyMatch(summarize);
    }

    /** Whether the call may run a method whose calls stay visible ({@link Options#visible}): then no summary answers it. */
    private boolean kept(Invocation invocation) {
        return options.visible().isPresent() && resolver.targets(invocation).stream().anyMatch(options.visible().get());
    }

    /**
     * The fields {@code object}'s constructor stores, in its caller's terms (empty when no summary says): what a
     * flow reads to say where inside an object a value sits.
     */
    public Map<FieldRef, Val> fields(Val.Obj object) {
        MethodRef constructor = new MethodRef(object.type(), object.constructor());
        Map<FieldRef, Val> fields = new LinkedHashMap<>();
        if (!summarize.test(constructor)) {
            return fields;
        }
        frames.push(new Frame(null));
        try {
            Optional<Summary> summary = summary(new Key(constructor, Context.NONE));
            if (summary.isPresent() && !bottom(summary)) {
                Substitution substitution = new Substitution(Optional.of(object), object.args(), this);
                for (CallEffect.Write write : summary.get().writes()) {
                    if (write.base() instanceof Val.This) {
                        fields.merge(write.field(), substitution.apply(write.value()), Dataflow::merge);
                    }
                }
            }
        } finally {
            frames.pop();
        }
        return fields;
    }

    /**
     * {@code value}, in the terms of the method that made {@code call}: {@code this} becomes its receiver, each
     * parameter the argument given, and a field read of an object the caller built what its constructor stored.
     */
    public Val substitute(Val value, Invocation call) {
        frames.push(new Frame(null));
        try {
            return new Substitution(call.receiver(), call.args(), this).apply(value);
        } finally {
            frames.pop();
        }
    }

    /**
     * Diagnostics from every summary computed so far ({@code SUMMARY_CYCLE}, {@code SUMMARY_DEPTH}), in the order they
     * arose.
     */
    public List<Diagnostic> diagnostics() {
        return List.copyOf(diagnostics);
    }

    /**
     * Why the call at {@code site} was left unanswered, where that is for a recursion cycle its summaries couldn't be
     * solved for ({@code SUMMARY_CYCLE}, {@code SUMMARY_DEPTH}): what it returns is read in no summary, so a value made
     * from it may be anything the cycle returns.
     */
    Optional<Diagnostic> unanswered(Site site) {
        // Asked for every call value a search reads, and almost always empty: a lookup would hash the site first.
        return cutCalls.isEmpty() ? Optional.empty() : Optional.ofNullable(cutCalls.get(site));
    }

    /** {@code method}'s summary, as a call from the top level would get it. */
    public Optional<Summary> summary(MethodRef method) {
        frames.push(new Frame(null));
        try {
            return summary(new Key(method, Context.NONE));
        } finally {
            frames.pop();
        }
    }

    /**
     * How many summaries may be computed one inside another on the stack ({@link #nesting}). Past it the search
     * unwinds, as a cancel does, and starts again from the method it had reached ({@link #summary(Key)}): a chain of
     * calls of any length is read through, with the Java stack never deeper than this many summaries. A thread whose
     * stack can't hold this many holds fewer ({@link #HOLDS}).
     */
    static final int MAX_NESTING = 256;

    /**
     * How many summaries the current thread's stack was found to hold, where it can't hold {@link #MAX_NESTING}: where
     * the stack ran out (a {@link StackOverflowError} in a search), the search unwound and the bound became half that
     * depth for every later search on the thread, so the guard fires before the stack runs out again. A thread's stack
     * doesn't change, so this is kept per thread, not per instance: an instance is shared by the statements of a scan,
     * whichever thread runs them.
     */
    private static final ThreadLocal<int[]> HOLDS = ThreadLocal.withInitial(() -> new int[] {MAX_NESTING});

    /** Summaries being computed one inside another on this search's stack ({@link #compute}). */
    private int nesting;
    /** The deepest {@link #nesting} the search reached since it last started: where the stack ran out, if it did. */
    private int deepest;
    /** The bound this search's thread holds: {@link #MAX_NESTING}, or fewer on a small stack ({@link #HOLDS}). */
    private int limit = MAX_NESTING;
    /** Set while a recursion cycle longer than {@link #limit} is read: past the bound its calls are cut. */
    private boolean cutting;
    /**
     * The summaries kept while a cycle was cut at a bound below {@link #MAX_NESTING}, which a thread with a larger
     * stack reads whole: dropped from the cache once the search ends, so they answer only the statement that cut them.
     */
    private final List<Key> provisional = new ArrayList<>();

    /** Unwinds a search nested {@link #limit} deep, to start again from {@code key} ({@link #summary(Key)}). */
    private static final class TooDeep extends dev.crain.bjteprobe.core.Cancellation.Cancelled {
        private final transient Key key;

        private TooDeep(Key key) {
            this.key = key;
        }
    }

    /**
     * The summary for a call made from the body at the top of {@link #frames} ({@link #summaryAt}). The outermost call
     * keeps a list of restarts on the heap: where the search got {@link #limit} deep, it unwinds to here, the method it
     * reached is summarised first, from here, and the search starts again, finding that summary kept. As summaries
     * don't depend on the order they are computed in, the answer is the same. A method that comes round again is in a
     * recursion cycle longer than the bound, which no restart can finish: it is read again with the calls past the
     * bound cut ({@code SUMMARY_DEPTH}).
     *
     * <p>Where the thread's stack runs out before the bound (a caller's thread with a small stack), the overflow is the
     * guard's trigger: the search unwinds as from the bound, its state is reset to what it was here, the bound is
     * lowered to half the depth it reached, for this thread from now on, and the search starts again. Only an overflow
     * with no summary nested to unwind (the stack ran out in the first body) is thrown on.
     */
    private Optional<Summary> summary(Key key) {
        if (nesting > 0) {
            return summaryAt(key);
        }
        int[] holds = HOLDS.get();
        int framesAtEntry = frames.size();
        Deque<Key> restarts = new ArrayDeque<>();
        Set<MethodRef> restarted = new HashSet<>();
        boolean wasCutting = cutting;
        limit = holds[0];
        try {
            while (true) {
                Key next = restarts.isEmpty() ? key : restarts.peek();
                deepest = 0;
                try {
                    Optional<Summary> summary = summaryAt(next);
                    if (restarts.isEmpty()) {
                        return summary;
                    }
                    restarts.pop();
                } catch (TooDeep deep) {
                    if (!restarted.add(deep.key.method())) {
                        cutting = true;
                    }
                    restarts.push(deep.key);
                } catch (StackOverflowError overflow) {
                    // Unwound as from the bound; what each level put in hand may not have been put back as the stack
                    // ran out, so the search's state is reset to this call's: nothing is under way below it.
                    reset(framesAtEntry);
                    int held = Math.min(deepest, limit) / 2;
                    if (held < 1) {
                        throw overflow;
                    }
                    limit = held;
                    holds[0] = held;
                }
            }
        } finally {
            cutting = wasCutting;
            if (!cutting && !provisional.isEmpty()) {
                provisional.forEach(cache::remove);
                provisional.clear();
            }
        }
    }

    /** How many summaries the current thread's stack holds, as far as its searches found: for tests. */
    static int held() {
        return HOLDS.get()[0];
    }

    /**
     * After the stack ran out: nothing is under way below the outermost call, which began with {@code framesAtEntry}
     * frames.
     */
    private void reset(int framesAtEntry) {
        while (frames.size() > framesAtEntry) {
            frames.pop();
        }
        nesting = 0;
        order.clear();
        low.clear();
        pending.clear();
        recursive.clear();
        current.clear();
        cycles.clear();
    }

    /** Keeps {@code summary} for {@code key}; for this search only where a cycle was cut short of the bound. */
    private void keep(Key key, Optional<Summary> summary) {
        cache.put(key, summary);
        if (cutting && limit < MAX_NESTING) {
            provisional.add(key);
        }
    }

    /**
     * The summary for a call made from the body at the top of {@link #frames}: final once its cycle is solved; while it
     * is being computed (a call back into a method whose summary is under way, or into the cycle being solved), its
     * current one, or none yet ({@link #BOTTOM}).
     */
    private Optional<Summary> summaryAt(Key key) {
        MethodRef method = key.method();
        Optional<Summary> done = cache.get(key);
        if (done != null) {
            return done;
        }
        Cycle solving = solving(method);
        if (solving != null) {
            join(solving);
            return inside(solving, method);
        }
        Integer at = order.get(method);
        if (at != null) {
            // A call back into a summary under way: a cycle, solved once the search finishes it.
            recursive.add(method);
            lower(at);
            return current.getOrDefault(method, BOTTOM);
        }
        // A cancellation check site: each summary computed. A cancelled one leaves no entry, so it is computed again.
        dev.crain.bjteprobe.core.Cancellation.check();
        Optional<Body> body = index.body(method).filter(found -> !found.blocks().isEmpty());
        if (body.isEmpty()) {
            keep(key, Optional.empty());
            return Optional.empty();
        }
        if (nesting >= limit) {
            if (!cutting) {
                // Unwound as a cancel is: what was under way leaves no entry, and is computed again on the restart.
                throw new TooDeep(key);
            }
            String bound = limit + " deep" + (limit < MAX_NESTING ? " (all this thread's stack holds)" : "");
            Diagnostic deep = Diagnostic.info("SUMMARY_DEPTH", "Summaries nest " + bound
                    + " in a recursion cycle longer than that, at " + method.owner().simpleName() + "#" + method.name()
                    + "; the call is left unanswered", Location.member(method.owner().binaryName(), method.key().render()));
            diagnostics.add(deep);
            cut.put(method, deep);
            return Optional.empty();
        }
        int mine = counter++;
        order.put(method, mine);
        low.put(method, mine);
        pending.push(method);
        Optional<Summary> summary;
        try {
            summary = compute(method, body.get());
        } catch (RuntimeException | Error failed) {
            forget(method);
            throw failed;
        }
        current.put(method, summary);
        int reached = low.get(method);
        lower(reached);
        if (reached != mine) {
            // Part of a cycle whose first method is still under way: its summary is final once that one's is.
            return summary;
        }
        List<MethodRef> component = new ArrayList<>();
        MethodRef popped;
        do {
            popped = pending.pop();
            order.remove(popped);
            low.remove(popped);
            component.add(popped);
        } while (!popped.equals(method));
        if (component.size() > 1 || recursive.contains(method)) {
            solve(new TreeSet<>(component));
        }
        Cycle outer = joined(component);
        for (MethodRef member : component) {
            recursive.remove(member);
            Optional<Summary> result = current.remove(member);
            if (outer == null) {
                keep(new Key(member, Context.NONE), result);
            }
        }
        if (outer != null) {
            // It calls into a cycle being solved, so it belongs to that cycle: solved with it, not kept now.
            outer.joining.addAll(component);
            return summary;
        }
        return cache.get(key);
    }

    /** No summary yet: a call to it answers nothing, as code that hasn't run yet ({@link CallEffect#BOTTOM}). */
    private static final Optional<Summary> BOTTOM = Optional.of(new Summary(null, Optional.empty(), List.of(), null, List.of(), List.of()));

    /** Whether a summary is {@link #BOTTOM}: none yet, in a cycle being solved. */
    private static boolean bottom(Optional<Summary> summary) {
        return summary.isPresent() && summary.get().method() == null;
    }

    /** {@code method}'s body analysed as a summary: what it returns and writes, and the calls it didn't follow. */
    private Optional<Summary> compute(MethodRef method, Body body) {
        Frame frame = new Frame(method);
        frames.push(frame);
        nesting++;
        deepest = Math.max(deepest, nesting);
        Flow flow;
        try {
            flow = Dataflow.analyze(body, Dataflow.entryValues(body), this);
        } finally {
            nesting--;
            frames.pop();
        }
        List<Gap> gaps = frame.gaps.values().stream()
                .filter(gap -> !gap.invocation().site().method().equals(method) || callerVisible(gap.invocation())).toList();
        List<CallEffect.Write> writes = escapingWrites(flow);
        return Optional.of(new Summary(method, flow.returned(), writes, flow, gaps, escapes(flow, writes)));
    }

    /**
     * Solves a cycle: from no summary for any of its methods, each computed in turn (in their order) with calls among
     * them answered by the others' current summaries, until a round changes none. Methods found during a round to call
     * back into it join it, and it is solved again from the start with them.
     */
    private void solve(Set<MethodRef> members) {
        Cycle cycle = new Cycle(members);
        cycles.addLast(cycle);
        try {
            while (true) {
                cycle.members.forEach(member -> current.put(member, BOTTOM));
                cycle.round = 0;
                cycle.unanswered = false;
                boolean settled = false;
                while (!settled && cycle.joining.isEmpty() && !cycle.abandoned) {
                    cycle.round++;
                    if (cycle.round > MAX_ROUNDS) {
                        cycle.unanswered = true;
                        MethodRef first = cycle.members.iterator().next();
                        Diagnostic unsettled = Diagnostic.info("SUMMARY_CYCLE", "The summaries of " + cycle.members.size()
                                + " methods calling each other, " + first.owner().simpleName() + "#" + first.name()
                                + " among them, didn't settle in " + MAX_ROUNDS + " rounds; the calls among them are left unanswered",
                                Location.member(first.owner().binaryName(), first.key().render()));
                        diagnostics.add(unsettled);
                        cycle.members.forEach(member -> cut.put(member, unsettled));
                    }
                    settled = true;
                    for (MethodRef member : cycle.members) {
                        Optional<Body> body = index.body(member).filter(found -> !found.blocks().isEmpty());
                        Optional<Summary> next = body.isEmpty() ? Optional.empty() : compute(member, body.get());
                        if (!same(next, current.get(member))) {
                            settled = false;
                        }
                        current.put(member, next);
                    }
                    if (cycle.unanswered) {
                        break;
                    }
                }
                if (cycle.joining.isEmpty() || cycle.abandoned) {
                    return;
                }
                cycle.members.addAll(cycle.joining);
                cycle.joining.clear();
            }
        } finally {
            cycles.removeLast();
        }
    }

    /** What a call into the cycle being solved answers: the callee's summary this round, opaque past widening, or none. */
    private Optional<Summary> inside(Cycle cycle, MethodRef method) {
        if (cycle.unanswered) {
            return Optional.empty();
        }
        Optional<Summary> known = current.getOrDefault(method, BOTTOM);
        if (cycle.round <= WIDEN_AFTER || known.isEmpty() || bottom(known)) {
            return known;
        }
        Summary summary = known.get();
        String why = "returned by " + method.owner().simpleName() + "#" + method.name() + ", which calls itself";
        return Optional.of(new Summary(summary.method(), summary.returned().map(value -> widened(value, why)), summary.writes().stream()
                .map(write -> new CallEffect.Write(write.base(), write.field(), widened(write.value(), why))).toList(), summary.flow(), summary.gaps(),
                summary.escapes()));
    }

    /** A value of a cycle past widening: opaque, with its sources, so a round adds nothing to it the last didn't. */
    private static Val widened(Val value, String why) {
        return value instanceof Val.Const || value instanceof Val.Param || value instanceof Val.This ? value : new Val.Opaque(why, value.sources());
    }

    /** Whether two rounds' summaries of a method say the same. */
    private static boolean same(Optional<Summary> one, Optional<Summary> other) {
        if (one == null || other == null || one.isPresent() != other.isPresent()) {
            return one == other;
        }
        if (one.isEmpty()) {
            return true;
        }
        Summary a = one.get();
        Summary b = other.get();
        return java.util.Objects.equals(a.method(), b.method()) && a.returned().equals(b.returned()) && a.writes().equals(b.writes())
                && a.gaps().equals(b.gaps()) && a.escapes().equals(b.escapes());
    }

    /** The innermost cycle being solved that holds {@code method}, if any. */
    private Cycle solving(MethodRef method) {
        java.util.Iterator<Cycle> inner = cycles.descendingIterator();
        while (inner.hasNext()) {
            Cycle cycle = inner.next();
            if (cycle.members.contains(method)) {
                return cycle;
            }
        }
        return null;
    }

    /**
     * A call into {@code cycle} from code its round is analysing: the summaries under way between that code and the
     * cycle's method being computed call back into it, so they belong to it, as do the methods of any cycle solved
     * inside it that they are in.
     */
    private void join(Cycle cycle) {
        for (Frame frame : frames) {
            if (frame.top() || cycle.members.contains(frame.method)) {
                break;
            }
            cycle.joining.add(frame.method);
        }
        boolean inner = false;
        for (Cycle each : cycles) {
            if (each == cycle) {
                inner = true;
            } else if (inner) {
                cycle.joining.addAll(each.members);
                cycle.joining.addAll(each.joining);
                each.joining.clear();
                each.abandoned = true;
            }
        }
    }

    /** The cycle being solved that one of {@code component}'s methods was found to belong to, if any. */
    private Cycle joined(List<MethodRef> component) {
        for (Cycle cycle : cycles) {
            if (component.stream().anyMatch(cycle.joining::contains)) {
                return cycle;
            }
        }
        return null;
    }

    /** The caller's search reaches {@code reached}: Tarjan's low link. Not from the top level, which no summary is. */
    private void lower(int reached) {
        Frame caller = frames.peek();
        if (caller == null || caller.top()) {
            return;
        }
        Integer known = low.get(caller.method);
        if (known != null && reached < known) {
            low.put(caller.method, reached);
        }
    }

    /** A search that failed (cancelled): what was under way is computed again next time. */
    private void forget(MethodRef failed) {
        while (!pending.isEmpty()) {
            MethodRef method = pending.pop();
            order.remove(method);
            low.remove(method);
            current.remove(method);
            recursive.remove(method);
            if (method.equals(failed)) {
                break;
            }
        }
    }

    // ---- Calls ----

    @Override
    public Optional<CallEffect> apply(Invocation invocation) {
        Optional<MethodModel> model = models.find(invocation, index.hierarchy());
        Runs runs = runs(invocation);
        if (runs == null) {
            // Not a virtual call on a value: a model first, then the method it names.
            if (model.isPresent()) {
                Optional<CallEffect> modelled = model.get().apply(invocation, this);
                if (modelled.isPresent()) {
                    return modelled;
                }
            }
            return summarised(invocation, resolver.targets(invocation).stream().filter(summarize).toList(), Optional.empty(), false);
        }
        // A model answers only for the library classes the receiver may be; an application class that may be the
        // receiver runs its own override, read from its summary; and where a library class may be the receiver and no
        // model answers (or the model can't produce its result), the call fails closed: code nothing answers may run
        // there.
        Optional<CallEffect> modelled = Optional.empty();
        boolean unanswered = false;
        if (runs.library()) {
            modelled = model.flatMap(found -> found.apply(invocation, this));
            unanswered = modelled.isEmpty() || runs.unmodelled();
        }
        if (runs.overrides().isEmpty()) {
            if (unanswered) {
                gap(Gap.Kind.UNANSWERED, invocation);
            }
            // A model's answer for code that may also call back into the application (Runs#unmodelled): both.
            return unanswered ? modelled.map(effect -> new CallEffect(effect.result(), effect.writes(), effect.escapes(), true)) : modelled;
        }
        return summarised(invocation, runs.overrides(), modelled, unanswered);
    }

    /**
     * What a virtual call on a value may run: the application methods whose summaries answer it
     * ({@code overrides}), and whether a library class's method may run too ({@code library}): one a model answers, or
     * nothing does. Null for a call that isn't virtual, or has no receiver.
     *
     * <ul>
     *   <li>A receiver whose class is known runs that class's method: an object allocated with {@code new} (its class's
     *       method: an application override, or the library's), a container a model made (the JDK's), or each of
     *       several such.</li>
     *   <li>Any other receiver may be any class the call's owner admits. The application's are the class hierarchy's
     *       ({@link #applicationOverrides}); a library class may be it wherever the owner is a library type, or an
     *       application class there inherits a library method. Where the resolver narrowed the call to fewer methods
     *       than the hierarchy (the one object a field is known to hold, a proxy's handler), it knows what runs, and
     *       its targets are taken as they are.</li>
     * </ul>
     *
     * A library method an application class inherits while overriding another of the library type's methods may call
     * back into that override, so no model answers for it ({@link #callsBack}); a lambda may be the receiver of an
     * application functional interface, except through a field of {@code this}, which a resolver narrows.
     *
     * <p>The possible classes are found from the class hierarchy, application classes only, from the type the call
     * names; a resolver that narrows is trusted. Not used: the receiver's static type where the dataflow knows it (a
     * parameter's, a field's declared type), which would be narrower for a {@code HashMap} parameter. A resolver can't
     * say its targets are exhaustive, so a resolver's narrowed set is still compared with the hierarchy's.
     */
    private Runs runs(Invocation invocation) {
        boolean dynamic = invocation.kind() == Expr.InvokeKind.VIRTUAL || invocation.kind() == Expr.InvokeKind.INTERFACE;
        if (!dynamic || invocation.receiver().isEmpty()) {
            return null;
        }
        Optional<Set<TypeName>> classes = exact(invocation.receiver().get());
        if (classes.isPresent()) {
            List<MethodRef> overrides = new ArrayList<>();
            boolean library = false;
            boolean unmodelled = false;
            for (TypeName type : classes.get()) {
                Optional<MethodRef> runs = type == JDK || type == LAMBDA ? Optional.empty()
                        : index.hierarchy().dispatch(type, invocation.method()).filter(MethodInfo::hasCode).map(MethodInfo::ref).filter(summarize);
                if (runs.isPresent()) {
                    if (!overrides.contains(runs.get())) {
                        overrides.add(runs.get());
                    }
                } else {
                    library = true;
                    unmodelled |= type == LAMBDA || type != JDK && callsBack(type, invocation.method().key());
                }
            }
            return new Runs(overrides, library, unmodelled);
        }
        List<MethodRef> named = resolver.targets(invocation);
        if (named.isEmpty()) {
            // The resolver knows of nothing that runs it with code (a proxy's handler takes the call, or there are too many).
            return new Runs(List.of(), true, false);
        }
        Runs hierarchy = applicationOverrides(invocation.method());
        if (hierarchy.withoutLambdas() != null && invocation.receiver().get() instanceof Val.Field field && field.base() instanceof Val.This) {
            // A field of this: a resolver narrows it where it knows what is set, and a lambda there is one it lists.
            hierarchy = hierarchy.withoutLambdas();
        }
        List<MethodRef> resolved = named.stream().filter(summarize).toList();
        if (!resolved.isEmpty() && !Set.copyOf(resolved).equals(Set.copyOf(hierarchy.overrides()))) {
            return new Runs(resolved, false, false);
        }
        return hierarchy;
    }

    /**
     * What a call may run: application overrides, and whether a library class's method may; {@code unmodelled}
     * where that library code is one no model can answer for: inherited by an application class that overrides another
     * of the library type's methods, which the library code may call back ({@code class Lru extends LinkedHashMap {
     * removeEldestEntry(..) }}: {@code put} calls it), or a lambda or method reference of an application interface.
     */
    private record Runs(List<MethodRef> overrides, boolean library, boolean unmodelled, Runs withoutLambdas) {
        Runs(List<MethodRef> overrides, boolean library, boolean unmodelled) {
            this(overrides, library, unmodelled, null);
        }
    }

    /** The class of a receiver a model made (a container): the JDK's, whichever it is. */
    private static final TypeName JDK = TypeName.of("java.lang.Object");
    /** The class of a lambda or method reference receiver: code no summary of an override answers. */
    private static final TypeName LAMBDA = TypeName.of("java.lang.invoke.LambdaForm");

    /**
     * The classes {@code receiver} may be, where the dataflow knows them: an allocation's, a model's container's
     * ({@link #JDK}), or each option's. Empty for any other value (a parameter, a field, a call's result).
     */
    private static Optional<Set<TypeName>> exact(Val receiver) {
        return switch (receiver) {
            case Val.Obj made -> Optional.of(Set.of(made.type()));
            case Val.Container ignored -> Optional.of(Set.of(JDK));
            case Val.Fn ignored -> Optional.of(Set.of(LAMBDA)); // a lambda or method reference: its code, which no override is
            case Val.OneOf options -> {
                Set<TypeName> all = new java.util.LinkedHashSet<>();
                for (Val option : options.options()) {
                    Optional<Set<TypeName>> one = exact(option);
                    if (one.isEmpty()) {
                        yield Optional.empty();
                    }
                    all.addAll(one.get());
                }
                yield Optional.of(all);
            }
            default -> Optional.empty();
        };
    }

    private final Map<MethodRef, Runs> overrides = new HashMap<>();

    /**
     * What a virtual call naming {@code method} may run on a receiver of any class: the application methods the class
     * hierarchy gives (the method's owner and its application subtypes, each concrete class's dispatch; none past
     * {@link Options#maxTargets()}), and whether a library class's method may run: the owner is a library type (a
     * library class may extend or implement it), an application class there inherits a library method, or none was
     * found. Memoised per method.
     */
    private Runs applicationOverrides(MethodRef method) {
        Runs known = overrides.get(method);
        if (known != null) {
            return known;
        }
        List<TypeName> candidates = new ArrayList<>();
        candidates.add(method.owner());
        candidates.addAll(index.hierarchy().applicationSubtypes(method.owner()));
        boolean library = index.origin(method.owner()) != Origin.APPLICATION;
        // A lambda or method reference may be the receiver of an application functional interface: its code is the
        // lambda's, which no override lists (Op o = a -> a[0] = "/b/**"; o.apply(p)).
        boolean lambdas = !library && functional(method.owner());
        boolean unmodelled = false;
        java.util.TreeSet<MethodRef> found = new java.util.TreeSet<>();
        for (TypeName candidate : candidates) {
            Optional<TypeInfo> type = index.type(candidate);
            if (type.isEmpty()) {
                library = true;
                continue;
            }
            if (type.get().isInterface() || type.get().is(java.lang.reflect.AccessFlag.ABSTRACT)) {
                continue;
            }
            Optional<MethodRef> runs = index.hierarchy().dispatch(candidate, method).filter(MethodInfo::hasCode).map(MethodInfo::ref);
            if (runs.isPresent() && summarize.test(runs.get())) {
                found.add(runs.get());
            } else {
                library = true;
                unmodelled |= index.origin(candidate) == Origin.APPLICATION && callsBack(candidate, method.key());
            }
        }
        Runs runs;
        if (found.size() > options.maxTargets()) {
            runs = new Runs(List.of(), true, false);
        } else {
            Runs without = new Runs(List.copyOf(found), library || found.isEmpty(), unmodelled);
            runs = lambdas ? new Runs(List.copyOf(found), true, true, without) : without;
        }
        overrides.put(method, runs);
        return runs;
    }

    private final Map<TypeName, Set<dev.crain.bjteprobe.code.MethodKey>> libraryOverrides = new HashMap<>();

    /**
     * Whether application class {@code type} (or an application superclass of it) overrides a method of a library
     * supertype other than {@code except} and {@code java.lang.Object}'s: library code it inherits may call that override
     * ({@code LinkedHashMap.put} calls {@code removeEldestEntry}, {@code AbstractList}'s iterator calls {@code get}),
     * so no model of the inherited method answers for it. Memoised per class.
     */
    private boolean callsBack(TypeName type, dev.crain.bjteprobe.code.MethodKey except) {
        Set<dev.crain.bjteprobe.code.MethodKey> overridden = libraryOverrides.computeIfAbsent(type, this::libraryOverrides);
        return overridden.stream().anyMatch(key -> !key.equals(except));
    }

    private Set<dev.crain.bjteprobe.code.MethodKey> libraryOverrides(TypeName type) {
        List<TypeInfo> library = index.hierarchy().supertypes(type).stream()
                .filter(supertype -> index.origin(supertype) != Origin.APPLICATION && !supertype.equals(TypeName.OBJECT))
                .map(index::type).flatMap(Optional::stream).toList();
        Set<dev.crain.bjteprobe.code.MethodKey> found = new HashSet<>();
        Optional<TypeInfo> current = index.type(type);
        while (current.isPresent() && current.get().origin() == Origin.APPLICATION) {
            for (MethodInfo declared : current.get().methods()) {
                if (declared.isStatic() || declared.is(java.lang.reflect.AccessFlag.PRIVATE) || declared.ref().name().startsWith("<")) {
                    continue;
                }
                if (library.stream().flatMap(supertype -> supertype.method(declared.ref().key()).stream())
                        .anyMatch(inherited -> index.hierarchy().overrides(declared, inherited) != Tri.FALSE)) {
                    found.add(declared.ref().key());
                }
            }
            current = current.get().superclass().flatMap(index::type);
        }
        return found;
    }

    /** Whether {@code type} is an interface with one abstract method, which a lambda or method reference may implement. */
    private boolean functional(TypeName type) {
        Optional<TypeInfo> info = index.type(type);
        if (info.isEmpty() || !info.get().isInterface()) {
            return false;
        }
        long abstracts = info.get().methods().stream().filter(method -> method.is(java.lang.reflect.AccessFlag.ABSTRACT) && !method.isStatic())
                .filter(method -> !Set.of("equals", "hashCode", "toString").contains(method.ref().name())).count();
        return abstracts == 1;
    }

    /**
     * The call answered by the summaries of {@code targets}, with what a model said for the library classes it may run
     * ({@code modelled}), and {@code unanswered} where code nothing answers may run too (the effect is then partial).
     */
    private Optional<CallEffect> summarised(Invocation invocation, List<MethodRef> targets, Optional<CallEffect> modelled, boolean unanswered) {
        if (targets.isEmpty() || kept(invocation)) {
            gap(Gap.Kind.UNANSWERED, invocation);
            return Optional.empty();
        }
        Val result = modelled.flatMap(CallEffect::result).orElse(null);
        List<CallEffect.Write> writes = new ArrayList<>(modelled.map(CallEffect::writes).orElse(List.of()));
        List<CallEffect.Escape> escapes = new ArrayList<>(modelled.map(CallEffect::escapes).orElse(List.of()));
        // A visible call's result (a flow's source) coming back across this call records it: its route.
        Substitution substitution = new Substitution(invocation.receiver(), invocation.args(), this, Optional.of(invocation.site()),
                method -> options.tracked().isPresent() && options.tracked().get().test(method));
        boolean known = modelled.isPresent();
        for (MethodRef target : targets) {
            Optional<Summary> summary = summary(new Key(target, Context.NONE));
            if (summary.isEmpty()) {
                Diagnostic why = cut.get(target);
                if (why != null) {
                    cutCalls.put(invocation.site(), why);
                }
                gap(Gap.Kind.UNANSWERED, invocation);
                return Optional.empty();
            }
            if (bottom(summary) || unreturned(target, summary.get(), invocation)) {
                // A method of a cycle being solved that has no summary yet, or one that hasn't returned yet: it adds
                // nothing this round.
                continue;
            }
            known = true;
            summary.get().gaps().forEach(this::inherit);
            result = Dataflow.merge(result, summary.get().returned().map(substitution::apply).orElse(null));
            for (CallEffect.Write write : summary.get().writes()) {
                writes.add(new CallEffect.Write(substitution.apply(write.base()), write.field(), substitution.apply(write.value())));
            }
            for (CallEffect.Escape escape : summary.get().escapes()) {
                escapes.add(new CallEffect.Escape(substitution.apply(escape.value()), "passes it to " + Escapes.signature(target) + ", which "
                        + escape.why()));
            }
        }
        if (!known) {
            // Every method it may run is in a cycle being solved, with no summary yet: no value yet, as code not run.
            return Optional.of(CallEffect.BOTTOM);
        }
        if (unanswered) {
            gap(Gap.Kind.UNANSWERED, invocation);
        }
        return Optional.of(new CallEffect(Optional.ofNullable(result), writes, escapes, unanswered));
    }

    /**
     * Whether {@code summary}, of a method of a cycle being solved, says nothing yet of a call that has a result: it
     * returns no value (no path to a return has been read with the summaries of this round), and writes nothing, so it
     * is as no summary yet ({@link #BOTTOM}). Read as an unanswered call instead, its result would go round the cycle,
     * a round at a time, and the cycle would never settle.
     */
    private boolean unreturned(MethodRef target, Summary summary, Invocation invocation) {
        return summary.returned().isEmpty() && summary.writes().isEmpty() && summary.escapes().isEmpty()
                && !dev.crain.bjteprobe.code.JvmType.returnType(invocation.method().descriptor()).equals(dev.crain.bjteprobe.code.JvmType.VOID)
                && solving(target) != null;
    }

    /**
     * What a lambda or method reference may write into of the values it captured: those its summary says it
     * writes a field of, or lets escape ({@link Summary#escapes}), each named with it: {@code captures it in
     * Probe#lambda$run$0(String[]), which stores into its elements}. A library method's (a bound {@code list::add}),
     * a constructor's, or one whose code can't be read or is past the depth, may write into any of them.
     */
    @Override
    public List<CallEffect.Escape> captured(Val.Fn fn) {
        if (fn.captured().isEmpty()) {
            return List.of();
        }
        MethodRef impl = fn.impl();
        boolean instance = fn.kind() != Expr.RefKind.STATIC && fn.kind() != Expr.RefKind.CONSTRUCTOR;
        if (fn.kind() == Expr.RefKind.CONSTRUCTOR || !summarize.test(impl)) {
            return all(fn, "binds it to " + Escapes.signature(impl) + ", which may write into it");
        }
        if (fn.captured().stream().noneMatch(Escapes::mayHold)) {
            // Only its caller's values (a parameter, this, a field): the lambda's code is read only where it captured
            // something of the method's own heap, which is where it matters; these may be written into (the cost: a
            // caller's array given to a helper whose lambda only reads it reads as not fixed in that caller).
            return all(fn, "captures it in " + Escapes.signature(impl) + ", which may write into it");
        }
        Optional<Summary> summary = summary(new Key(impl, Context.NONE));
        if (bottom(summary)) {
            return List.of();
        }
        if (summary.isEmpty()) {
            return all(fn, "captures it in " + Escapes.signature(impl) + ", whose code can't be read, which may write into it");
        }
        summary.get().gaps().forEach(this::inherit);
        Optional<Val> receiver = instance ? Optional.of(fn.captured().getFirst()) : Optional.empty();
        List<Val> args = instance ? fn.captured().subList(1, fn.captured().size()) : fn.captured();
        Substitution substitution = new Substitution(receiver, args, this);
        String in = "captures it in " + Escapes.signature(impl) + ", which ";
        List<CallEffect.Escape> escapes = new ArrayList<>();
        for (CallEffect.Write write : summary.get().writes()) {
            if (captured(write.base(), instance, args.size())) {
                escapes.add(new CallEffect.Escape(substitution.apply(write.base()), in + "writes " + Escapes.field(write.field())));
            }
        }
        for (CallEffect.Escape escape : summary.get().escapes()) {
            if (captured(escape.value(), instance, args.size())) {
                escapes.add(new CallEffect.Escape(substitution.apply(escape.value()), in + escape.why()));
            }
        }
        // What it returns of what it captured goes to whoever runs it, which may write into it
        // (Supplier<String[]> s = () -> paths; library.supply(s)).
        summary.get().returned().filter(Escapes::relevant).filter(value -> captured(value, instance, args.size()))
                .ifPresent(value -> escapes.add(new CallEffect.Escape(substitution.apply(value), in + "returns it")));
        return escapes;
    }

    /**
     * Whether code given {@code fn} may write into what it applies it to (a model applying it, {@code Stream.peek(h ->
     * h.name = "b")}): its summary writes a field of, or lets escape, a parameter it is passed, not one it
     * captured. A library method reference, or one whose code can't be read, may. A constructor reference
     * ({@code Foo::new}) never does, whatever its constructor's code: a constructor's writes to objects other than the
     * one it makes aren't read, so after {@code list.stream().map(Holder::new).toList()} the list's elements read as
     * they were before, even where {@code Holder}'s constructor writes a field of what it is given.
     */
    @Override
    public boolean writesParameters(Val.Fn fn) {
        MethodRef impl = fn.impl();
        if (fn.kind() == Expr.RefKind.CONSTRUCTOR || !summarize.test(impl)) {
            return fn.kind() != Expr.RefKind.CONSTRUCTOR;
        }
        Optional<Summary> summary = summary(new Key(impl, Context.NONE));
        if (summary.isEmpty()) {
            return true;
        }
        if (bottom(summary)) {
            return false;
        }
        boolean instance = fn.kind() != Expr.RefKind.STATIC;
        int captured = fn.captured().size() - (instance && !fn.captured().isEmpty() ? 1 : 0);
        boolean unbound = instance && fn.captured().isEmpty();
        java.util.function.Predicate<Val> passed = value -> value.sources().stream()
                .map(source -> source instanceof Source.Path path ? path.root() : source)
                .anyMatch(root -> root instanceof Source.Param param && param.index() >= captured || unbound && root instanceof Source.This);
        return summary.get().writes().stream().anyMatch(write -> passed.test(write.base()))
                || summary.get().escapes().stream().anyMatch(escape -> passed.test(escape.value()));
    }

    private static List<CallEffect.Escape> all(Val.Fn fn, String why) {
        return fn.captured().stream().map(value -> new CallEffect.Escape(value, why)).toList();
    }

    /** Whether a lambda's value is rooted at what it captured: its {@code this}, or one of its first {@code count} parameters. */
    private static boolean captured(Val value, boolean instance, int count) {
        return value.sources().stream().map(source -> source instanceof Source.Path path ? path.root() : source)
                .anyMatch(root -> root instanceof Source.Param param && param.index() < count || instance && root instanceof Source.This);
    }

    /** A field of an object, from what its constructor stores there. */
    @Override
    public Optional<Val> field(Val.Obj object, FieldRef field) {
        MethodRef constructor = new MethodRef(object.type(), object.constructor());
        if (!summarize.test(constructor)) {
            return JdkModels.constructed(object, field, index.hierarchy());
        }
        Optional<Summary> summary = summary(new Key(constructor, Context.NONE));
        if (summary.isEmpty() || bottom(summary)) {
            return Optional.empty();
        }
        summary.get().gaps().forEach(this::inherit);
        Val stored = null;
        for (CallEffect.Write write : summary.get().writes()) {
            if (write.base() instanceof Val.This && write.field().name().equals(field.name())) {
                stored = Dataflow.merge(stored, write.value());
            }
        }
        Substitution substitution = new Substitution(Optional.of(object), object.args(), this);
        return Optional.ofNullable(stored).map(substitution::apply);
    }

    /**
     * A call the current body doesn't follow, kept when it was given anything but constants; not a constructor's
     * call of its superclass's (or another of its own), which only sees the object being built.
     */
    private void gap(Gap.Kind kind, Invocation invocation) {
        boolean given = invocation.receiver().filter(value -> !value.sources().isEmpty()).isPresent()
                || invocation.args().stream().anyMatch(arg -> !arg.sources().isEmpty());
        boolean construction = invocation.method().name().equals("<init>") && invocation.receiver().orElse(null) instanceof Val.This;
        if (given && !construction) {
            frames.peek().gaps.put(List.of(kind, invocation.method(), invocation.site()), new Gap(kind, invocation));
        }
    }

    /** A gap of a summary the current body used. */
    private void inherit(Gap gap) {
        frames.peek().gaps.putIfAbsent(List.of(gap.kind(), gap.invocation().method(), gap.invocation().site()), gap);
    }

    private static boolean callerVisible(Invocation invocation) {
        return invocation.receiver().filter(Summaries::fromCaller).isPresent() || invocation.args().stream().anyMatch(Summaries::fromCaller);
    }

    /** Whether a value holds anything its method's caller gave: a parameter, {@code this}, a static field. */
    private static boolean fromCaller(Val value) {
        return value.sources().stream().map(source -> source instanceof Source.Path path ? path.root() : source)
                .anyMatch(root -> root instanceof Source.Param || root instanceof Source.This || root instanceof Source.Static);
    }

    // ---- Functions, for models ----

    @Override
    public Val call(Val function, List<Val> args, Site site) {
        return switch (function) {
            case Val.Fn fn -> {
                List<Val> all = new ArrayList<>(fn.captured());
                all.addAll(args);
                MethodRef impl = fn.impl();
                if (fn.kind() == Expr.RefKind.CONSTRUCTOR) {
                    Val.Obj created = new Val.Obj(impl.owner(), impl.key(), all, site);
                    applied(new Invocation(site, Expr.InvokeKind.SPECIAL, impl, Optional.of(created), all));
                    yield created;
                }
                Expr.InvokeKind kind;
                Optional<Val> receiver = Optional.empty();
                switch (fn.kind()) {
                    case STATIC -> kind = Expr.InvokeKind.STATIC;
                    case VIRTUAL, INTERFACE, SPECIAL -> {
                        kind = fn.kind() == Expr.RefKind.INTERFACE ? Expr.InvokeKind.INTERFACE
                                : fn.kind() == Expr.RefKind.SPECIAL ? Expr.InvokeKind.SPECIAL : Expr.InvokeKind.VIRTUAL;
                        if (all.isEmpty()) {
                            yield opaque("applied function", function, args);
                        }
                        receiver = Optional.of(all.removeFirst());
                    }
                    default -> {
                        yield opaque("applied function", function, args);
                    }
                }
                Invocation invocation = new Invocation(site, kind, impl, receiver, all);
                applied(invocation);
                Optional<Val> result = apply(invocation).flatMap(CallEffect::result);
                yield result.orElseGet(() -> new Val.Call(impl, invocation.receiver(), invocation.args(), site));
            }
            case Val.OneOf oneOf -> {
                Val all = null;
                for (Val option : oneOf.options()) {
                    all = Dataflow.merge(all, call(option, args, site));
                }
                yield all;
            }
            default -> opaque("applied function", function, args);
        };
    }

    /** A function the top-level body applied, by site and method: its flow's calls don't list it. */
    private void applied(Invocation invocation) {
        Frame top = frames.peek();
        if (top != null && top.top()) {
            top.applied.put(List.of(invocation.site(), invocation.method()), invocation);
        }
    }

    private static Val opaque(String why, Val function, List<Val> args) {
        TreeSet<Source> sources = new TreeSet<>(function.sources());
        args.forEach(arg -> sources.addAll(arg.sources()));
        return new Val.Opaque(why, sources);
    }

    // ---- What a summary keeps ----

    /**
     * Writes the caller can see: to objects reached from {@code this}, a parameter or a static field, and to objects
     * this method allocated that escape (returned, or stored where the caller can see).
     */
    private static List<CallEffect.Write> escapingWrites(Flow flow) {
        List<CallEffect.Write> all = new ArrayList<>();
        for (FieldWrite write : flow.writes()) {
            write.base().ifPresent(base -> all.add(new CallEffect.Write(base, write.field(), write.value())));
        }
        Set<Site> escaping = new HashSet<>();
        flow.returned().ifPresent(value -> allocations(value, escaping));
        thrown(flow).forEach(value -> allocations(value, escaping));
        LinkedHashSet<CallEffect.Write> kept = new LinkedHashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (CallEffect.Write write : all) {
                if (!kept.contains(write) && (callerVisible(write.base()) || write.base() instanceof Val.Obj obj && escaping.contains(obj.site()))) {
                    kept.add(write);
                    allocations(write.value(), escaping);
                    grew = true;
                }
            }
        }
        return List.copyOf(kept);
    }

    /**
     * The escapes a caller can see: of values its caller gave (a parameter, {@code this}, a static field, or
     * what they lead to), or allocations that reach it (returned, or stored where it can see), one per value.
     */
    private static List<CallEffect.Escape> escapes(Flow flow, List<CallEffect.Write> writes) {
        if (flow.escapes().isEmpty()) {
            return List.of();
        }
        Set<Site> escaping = new HashSet<>();
        flow.returned().ifPresent(value -> allocations(value, escaping));
        thrown(flow).forEach(value -> allocations(value, escaping));
        writes.forEach(write -> allocations(write.value(), escaping));
        // What this method stored into an object its caller sees, the caller sees stored there, through the write: it
        // escapes in the caller with that object, if it does, so the store's own escape isn't repeated (an array that
        // reaches the caller counts, below, as an object does).
        Set<Val> written = new HashSet<>();
        writes.stream().filter(write -> callerVisible(write.base())).forEach(write -> written.add(write.value()));
        Map<Val, CallEffect.Escape> kept = new LinkedHashMap<>();
        for (CallEffect.Escape escape : flow.escapes()) {
            Val value = escape.value();
            if (escape.why().startsWith(Dataflow.STORES) && written.contains(value)) {
                continue;
            }
            if (callerVisible(value) || Escapes.mayHold(value) && (fromCaller(value) || value.sources().stream()
                    .anyMatch(source -> source instanceof Source.Alloc alloc && escaping.contains(alloc.site())))) {
                kept.putIfAbsent(escape.value(), escape);
            }
        }
        return List.copyOf(kept.values());
    }

    /**
     * What the method throws out to its caller: like what it returns, its allocations reach the caller, so
     * what was stored into them is the caller's to see ({@code throw new KBox(list)}, the list holding an array the
     * caller's holder keeps too).
     */
    private static List<Val> thrown(Flow flow) {
        return flow.escapes().stream().filter(escape -> escape.why().equals(Dataflow.THROWN_OUT)).map(CallEffect.Escape::value).toList();
    }

    private static boolean callerVisible(Val base) {
        return Val.path(base).map(source -> source instanceof Source.Path path ? path.root() : source)
                .filter(root -> root instanceof Source.Param || root instanceof Source.This || root instanceof Source.Static)
                .isPresent();
    }

    private static void allocations(Val value, Set<Site> sites) {
        Vals.transform(value, node -> {
            if (node instanceof Val.Obj obj) {
                sites.add(obj.site());
            } else if (node instanceof Val.ArrayOf array) {
                // An array too: a thrown Box(p) whose p the caller's holder keeps reaches the caller.
                sites.add(array.site());
            }
            return node;
        });
    }
}
