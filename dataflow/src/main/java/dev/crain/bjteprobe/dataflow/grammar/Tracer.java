package dev.crain.bjteprobe.dataflow.grammar;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.code.ir.Terminator;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Vocabulary;
import dev.crain.bjteprobe.dataflow.Arguments;
import dev.crain.bjteprobe.dataflow.CallFact;
import dev.crain.bjteprobe.dataflow.Flow;
import dev.crain.bjteprobe.dataflow.Invocation;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Source;
import dev.crain.bjteprobe.dataflow.StaticFields;
import dev.crain.bjteprobe.dataflow.StaticType;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Trace.Outcome;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Runs a {@link Grammar} over a method's calls. It follows values, not syntax: the result of a recognised call is in
 * the transition's state, so a chain ({@code a().b().c()}), a local ({@code x = a(); x.b()}) and a lambda's parameter
 * all trace the same way. A traced value passed to an application method is followed into it, so a helper's steps are
 * its caller's chain, and a traced value it returns goes on there; a value of a root type passed to one before anything
 * was called on it enters the grammar at that call ({@code configure(http).build()}). A function passed where a
 * transition customizes is followed into its body. A call the grammar doesn't recognise is handled by the
 * receiver's state's {@link Unrecognised} policy, and recorded on the trace either way. When a later call resolves an
 * opaque value, its step lists the unrecognised calls it read past ({@link Trace.Step#skipped}). An opaque value from a
 * {@link Unrecognised#nestedOpaque nested} policy sits in a scope inside its receiver's, so the {@code and()} that
 * resolves it returns to the receiver's state. A call on an opaque value that is declared to return the type of a value
 * it is nested in returns to that value ({@link Outcome#RETURNED RETURNED}): a sub-configuration's method that returns
 * its configurer. Each step records the step whose result it was called on ({@link Trace.Step#receiver}), so an access
 * rule pairs with its matcher by value, not by position.
 *
 * <p>An effect reads a call's arguments as the code fixes them ({@link Arguments}): a static field holding text, set
 * once to constants by its class initialiser and never written ({@code requestMatchers(ADMIN_PATHS)}), is what it holds
 * ({@link StaticFields}); a parameter holding text of a helper or lambda the trace followed into
 * ({@code requestMatchers(paths)} in {@code configure(HttpSecurity http, String[] paths)}) is what the caller passed at
 * that call ({@code configure(http, new String[]{"/admin/**"})}), read the same way in the caller's terms, so two callers
 * of one helper each have their own values. One the code doesn't fix (a parameter of the method the trace starts at, a
 * value the caller computes, an array something may write into) stays as written, and the step says why
 * ({@link Trace.Step#unfixed}), which makes its chain partial.
 *
 * <p>The types it reads are bound from the generic signatures ({@link StaticType}): {@code B tweak()} on a builder
 * returns that builder, {@code O build()} on HttpSecurity a DefaultSecurityFilterChain, a configurer's {@code H and()}
 * HttpSecurity, and {@code getSharedObject(X.class)} an X. A type nothing binds is erased, and a step whose outcome
 * rests on one says so ({@link Trace.Step#erased}).
 *
 * <p>A traced value given to code the tracer doesn't follow is {@link Outcome#HANDED HANDED}, which makes its chain
 * partial in every kind:
 * <ul>
 *   <li>Every grammar hands, not only the security ones: the argument is the tracer's, and a client or router value
 *       given to a library method may be configured there too.</li>
 *   <li>A value of a root type nothing was called on yet enters the grammar where it is handed
 *       ({@code applyDefaultSecurity(http); http.formLogin(..)} is one partial chain).</li>
 *   <li>A held value counts: a lambda capturing it, an object made with it, an array of it, given to any call that
 *       doesn't follow it.</li>
 *   <li>A function given to a call the grammar doesn't recognise is followed where the grammar
 *       {@link Grammar#searchesFunctions searches} them (the security grammars), its parameter opaque and only searched
 *       ({@link Frame#searched}): a matcher set through {@code c.and()} is read as the chain's {@code SecurityMatcher}.</li>
 *   <li>What a followed function captured that is traced is that value inside it, in a customizer the grammar
 *       recognises too.</li>
 * </ul>
 *
 * <p>A mutable object that holds the chain hands it: what a held value holds includes what the method's heap says was
 * stored into an object it allocated ({@link #held}).
 * <ul>
 *   <li>The heap is the method's ({@link Flow#objects}), not the moment's: what is stored into an object anywhere in
 *       the method is held by it at every call, so the calls that fill it are given the chain too
 *       ({@code chains.add(http)}, {@code holder.setHttp(http)}: {@code HANDED}), and a chain nothing was called on yet
 *       enters the grammar at the first call given the object.</li>
 *   <li>A write of a traced value into an object the method did not allocate is {@code HANDED} at the write
 *       ({@link #writes}), so a holder it was given ({@code holder.setHttp(http)} for a parameter {@code holder}), one
 *       a lambda filled, {@code this.http = http} and a static's each leave the chain partial, not complete.</li>
 * </ul>
 *
 * <p>Besides {@link #writes}, a slot of an object or array that escapes into a lambda, or into a call that may write
 * it, is not fixed (the dataflow's heap, {@link dev.crain.bjteprobe.dataflow.Escapes}), so a step given
 * {@code paths[0]} after {@code () -> paths[0] = "/b/**"} reads no pattern, and says why ({@link Arguments}).
 */
public final class Tracer<S extends Enum<S>, E extends Effect> {
    /** Helpers and lambdas nested deeper than this aren't followed; the trace records a {@link Outcome#CUT CUT} step. */
    public static final int MAX_NESTING = 6;
    /** How deep {@link #held} looks into values made of others for a traced one. */
    private static final int HELD_DEPTH = 8;
    private static final SortedMap<Site, SortedMap<String, Val>> EMPTY_HEAP = Collections.emptySortedMap();

    /**
     * Where a traced value is: its possible states (one, unless it is opaque), the frame a {@link Transition.Scope#CLOSE
     * CLOSE} returns to, the index of its root step, the index of the step whose result it is ({@link Trace.Step#receiver}
     * for the calls made on it), its static type, and while it is opaque, the indexes of the {@link Outcome#OPAQUE OPAQUE}
     * steps since it went opaque (empty otherwise). A value is opaque exactly when it has such steps, so an opaque value
     * with a single candidate is still resolved by the next call it recognises. A {@code searched} frame is the
     * parameter of a function given to a call the grammar doesn't recognise ({@link #search}), and what is called on it:
     * none of its candidates recognises a call, so nothing in it is read as an effect by a guess; a call that returns a
     * value it is nested in ({@code c.and()}) returns there, as on any opaque value.
     *
     * <p>The type is the one the call that made the value returns, bound from the generic signatures; the receiver's
     * type for a value entering the grammar; or a lambda's parameter type, bound from what the customizing method takes
     * (a {@code Customizer<T>}'s {@code T}). A value that a call returns to an existing frame ({@code and()}, a kept
     * builder method) keeps that frame's type. {@code Object} when it says nothing.
     */
    private record Frame<S extends Enum<S>>(Set<S> states, Frame<S> parent, int root, int producer, StaticType type, List<Integer> skipped,
            boolean searched) {
        Frame {
            skipped = List.copyOf(skipped);
        }

        /** A frame known to be in one state. */
        Frame(Set<S> states, Frame<S> parent, int root, int producer, StaticType type) {
            this(states, parent, root, producer, type, List.of(), false);
        }

        Frame(Set<S> states, Frame<S> parent, int root, int producer, StaticType type, List<Integer> skipped) {
            this(states, parent, root, producer, type, skipped, false);
        }

        boolean opaque() {
            return !skipped.isEmpty();
        }

        /** This opaque frame, after one more unrecognised call (step {@code index}), which made the value, of {@code type}. */
        Frame<S> skipping(int index, StaticType type) {
            List<Integer> more = new ArrayList<>(skipped);
            more.add(index);
            return new Frame<>(states, parent, root, index, type, more, searched);
        }

        /** The same place in the grammar, for the value step {@code index} returned. */
        Frame<S> madeBy(int index) {
            return index == producer ? this : new Frame<>(states, parent, root, index, type, skipped, searched);
        }
    }

    /** The one state among a frame's that recognises a call, and its transition. */
    private record Match<S extends Enum<S>, E extends Effect>(S state, Transition<S, E> transition) {
    }

    /**
     * Where a trace is: the methods it is inside, one calling the next (a method met again is a cycle, and isn't
     * followed), and every helper and lambda it was followed into ({@link Trace#entered}), a helper that only passes
     * the builder on to another included.
     */
    private static final class Path {
        private final Set<MethodRef> open = new HashSet<>();
        private final Set<MethodRef> entered = new LinkedHashSet<>();

        Path(MethodRef start) {
            open.add(start);
        }

        boolean contains(MethodRef method) {
            return open.contains(method);
        }

        /** Goes into {@code method}; false, and nothing changes, when the trace is already inside it. */
        boolean enter(MethodRef method) {
            if (!open.add(method)) {
                return false;
            }
            entered.add(method);
            return true;
        }

        void leave(MethodRef method) {
            open.remove(method);
        }
    }

    private final Grammar<S, E> grammar;
    private final Vocabulary vocabulary;
    private final CodeIndex index;
    private final Summaries summaries;
    private final int maxNesting;
    private final StaticFields statics;
    private final Map<Symbol, Resolved> resolved = new HashMap<>();
    private final Map<TypeName, Optional<S>> roots = new HashMap<>();
    /**
     * The heap of each method being walked ({@link Flow#objects}: what was stored into each object it allocated, by it
     * or by the calls it made), by the states map of that walk, so {@link #held} reads the heap of the method whose
     * values it is asked about.
     */
    private final Map<Map<Val, Frame<S>>, SortedMap<Site, SortedMap<String, Val>>> heaps = new IdentityHashMap<>();

    /** A tracer for {@code grammar}, following helpers and customizers up to {@link #MAX_NESTING} deep. */
    public Tracer(Grammar<S, E> grammar, Vocabulary vocabulary, CodeIndex index, Summaries summaries) {
        this(grammar, vocabulary, index, summaries, MAX_NESTING);
    }

    /**
     * A tracer for {@code grammar}, following helpers and customizers up to {@code maxNesting} deep.
     *
     * @param maxNesting how deep into helpers and customizers to follow; {@link #MAX_NESTING} unless testing the bound
     */
    public Tracer(Grammar<S, E> grammar, Vocabulary vocabulary, CodeIndex index, Summaries summaries, int maxNesting) {
        this.grammar = grammar;
        this.vocabulary = vocabulary;
        this.index = index;
        this.summaries = summaries;
        this.maxNesting = maxNesting;
        this.statics = new StaticFields(index, summaries, this::readsArguments);
    }

    public Grammar<S, E> grammar() {
        return grammar;
    }

    /** The grammar's trace of {@code method}'s calls, from its own code; empty where it has no code. */
    public Trace<S, E> trace(MethodRef method) {
        List<Trace.Step<S, E>> steps = new ArrayList<>();
        Path path = new Path(method);
        summaries.analyze(method).ifPresent(flow -> walk(flow, new HashMap<>(), 0, steps, path, Arguments.start(method, statics)));
        return new Trace<>(method, steps, path.entered);
    }

    /** @param arguments what the method's parameters hold on the path the trace took to it */
    private void walk(Flow flow, Map<Val, Frame<S>> states, int depth, List<Trace.Step<S, E>> out, Path visiting, Arguments arguments) {
        heaps.put(states, flow.objects());
        try {
            calls(flow, states, depth, out, visiting, arguments);
            writes(flow, states, depth, out);
        } finally {
            heaps.remove(states);
        }
    }

    private void calls(Flow flow, Map<Val, Frame<S>> states, int depth, List<Trace.Step<S, E>> out, Path visiting, Arguments arguments) {
        for (CallFact call : flow.calls()) {
            Invocation invocation = call.invocation();
            Frame<S> frame = invocation.receiver().map(states::get).orElse(null);
            if (frame == null && invocation.receiver().isEmpty()) {
                Optional<Transition<S, E>> factory = factory(invocation);
                if (factory.isPresent()) {
                    Transition<S, E> made = factory.get();
                    int root = out.size();
                    Call read = call(invocation, arguments);
                    Optional<E> effect = made.effectOf(read);
                    out.add(new Trace.Step<>(root, root, Trace.Step.NO_RECEIVER, depth, Outcome.ROOT, EnumSet.of(made.to()),
                            invocation.method().name(), invocation.args(), effect, List.of(), invocation.site(), List.of(),
                            reported(made, read, effect)));
                    call.result().ifPresent(result -> states.put(result, new Frame<>(EnumSet.of(made.to()), null, root, root,
                            StaticType.returnedBy(index, invocation.method(), Optional.empty(), invocation.args()))));
                    continue;
                }
            }
            if (frame == null && invocation.receiver().isPresent()) {
                Optional<S> root = root(invocation.method().owner());
                if (root.isPresent()) {
                    int at = out.size();
                    // The value entering the grammar is the ROOT step's: the calls made on it have that step as receiver.
                    frame = new Frame<>(EnumSet.of(root.get()), null, at, at, StaticType.of(invocation.method().owner()));
                    states.put(invocation.receiver().get(), frame);
                    out.add(new Trace.Step<>(at, at, Trace.Step.NO_RECEIVER, depth, Outcome.ROOT, EnumSet.of(root.get()), "",
                            List.of(invocation.receiver().get()), Optional.empty(), List.of(), invocation.site()));
                }
            }
            if (frame == null) {
                followIntoHelper(call, flow, states, depth, out, visiting, arguments);
                continue;
            }
            step(call, frame, states, depth, out, visiting, arguments);
        }
    }

    /** A call on a traced value: a transition, or the receiver's state's policy for calls it doesn't recognise. */
    private void step(CallFact call, Frame<S> frame, Map<Val, Frame<S>> states, int depth, List<Trace.Step<S, E>> out,
            Path visiting, Arguments arguments) {
        Invocation invocation = call.invocation();
        int at = out.size();
        Optional<Match<S, E>> match = frame.searched() ? Optional.empty() : match(frame.states(), invocation);
        if (match.isPresent()) {
            S state = match.get().state();
            Transition<S, E> transition = match.get().transition();
            boolean opaque = frame.opaque();
            List<Trace.Step<S, E>> skipped = frame.skipped().stream().map(out::get).toList();
            Call read = call(invocation, arguments);
            Optional<E> effect = transition.effectOf(read);
            out.add(new Trace.Step<>(at, frame.root(), frame.producer(), depth, opaque ? Outcome.RESOLVED : Outcome.RECOGNISED,
                    EnumSet.of(state), invocation.method().name(), invocation.args(), effect, skipped, invocation.site(), List.of(),
                    reported(transition, read, effect), Optional.of(invocation.method())));
            Frame<S> known = opaque ? new Frame<>(EnumSet.of(state), frame.parent(), frame.root(), frame.producer(), frame.type()) : frame;
            Frame<S> next;
            if (transition.customize().isPresent() && transition.customize().getAsInt() < invocation.args().size()) {
                customize(transition.customize().getAsInt(), transition.to(), invocation, frame, at, depth + 1, states, out, visiting, arguments);
                next = known;
            } else {
                next = switch (transition.scope()) {
                    case OPEN -> new Frame<>(EnumSet.of(transition.to()), known, frame.root(), at, returned(invocation, frame));
                    case STAY -> new Frame<>(EnumSet.of(transition.to()), known.parent(), frame.root(), at, returned(invocation, frame));
                    case CLOSE -> known.parent();
                    case END -> null;
                };
            }
            // Its other arguments that hold a traced value inside another (an object made with it, a lambda capturing
            // it; not the customizer it followed) are handed to the library method (authorizeHttpRequests(new
            // MyRules(http))). A traced value given as itself is what the grammar reads the call for (a nested route, a
            // converter set on another).
            for (int i = 0; i < invocation.args().size(); i++) {
                Val arg = invocation.args().get(i);
                if (transition.customize().orElse(-1) != i && !states.containsKey(arg)) {
                    List<Frame<S>> given = new ArrayList<>();
                    held(arg, states).forEach(held -> addOnce(given, held));
                    given.forEach(held -> handedStep(held, invocation, depth, out));
                }
            }
            if (next != null) {
                call.result().ifPresent(value -> states.put(value, next.madeBy(at)));
            }
            return;
        }
        Outcome outcome;
        Frame<S> next;
        List<Trace.Step<S, E>> readPast = List.of();
        // Where the outcome rests on the type the call returns (keepSelf, or returning to an enclosing value), an erased one says so.
        List<String> erased = new ArrayList<>();
        StaticType returned = call.result().isPresent() ? returned(invocation, frame) : StaticType.OBJECT;
        Optional<Frame<S>> enclosing = frame.opaque() && call.result().isPresent() ? returnsTo(frame, invocation, returned) : Optional.empty();
        if (call.result().isEmpty()) {
            outcome = Outcome.KEPT;
            next = null;
        } else if (enclosing.isPresent()) {
            // Declared to return a value this opaque one is nested in: it is that value again, and the scopes between close.
            outcome = Outcome.RETURNED;
            next = enclosing.get();
            readPast = frame.skipped().stream().map(out::get).toList();
            returned.renderErasure().ifPresent(erased::add);
            enclosing.get().type().renderErasure().filter(note -> !erased.contains(note)).ifPresent(erased::add);
        } else if (frame.opaque()) {
            // Still opaque: none of the candidates recognises it (or more than one does), and it returns to no enclosing value.
            outcome = Outcome.OPAQUE;
            next = frame.skipping(at, returned);
            returned.renderErasure().ifPresent(erased::add);
        } else {
            Unrecognised<S> policy = grammar.unrecognised(frame.states().iterator().next());
            if (policy instanceof Unrecognised.KeepSelf<S> keepSelf) {
                policy = returnsSelf(invocation, frame, returned) ? Unrecognised.keep() : keepSelf.otherwise();
                returned.renderErasure().ifPresent(erased::add);
            }
            switch (policy) {
                case Unrecognised.KeepSelf<S> never -> throw new IllegalStateException("keepSelf was resolved above");
                case Unrecognised.Keep<S> keep -> {
                    outcome = Outcome.KEPT;
                    next = frame;
                }
                case Unrecognised.Drop<S> drop -> {
                    outcome = Outcome.DROPPED;
                    next = null;
                }
                case Unrecognised.Opaque<S> opaque -> {
                    // Nested: a CLOSE that resolves it returns to this frame. Otherwise it is this frame's sibling.
                    outcome = Outcome.OPAQUE;
                    Frame<S> parent = opaque.nested() ? frame : frame.parent();
                    next = new Frame<>(opaque.candidates(), parent, frame.root(), at, returned, List.of(at));
                }
            }
        }
        // The functions it is given that the grammar searches: followed below, after the call's step.
        List<Integer> followed = new ArrayList<>();
        if (grammar.searchesFunctions() && outcome != Outcome.DROPPED) {
            for (int i = 0; i < invocation.args().size(); i++) {
                if (invocation.args().get(i) instanceof Val.Fn fn && searchable(fn, depth + 1, visiting)) {
                    followed.add(i);
                }
            }
        }
        out.add(new Trace.Step<>(at, frame.root(), frame.producer(), depth, outcome, frame.states(), invocation.method().name(),
                invocation.args(), Optional.empty(), readPast, invocation.site(), erased, List.of(), Optional.of(invocation.method()), followed));
        if (grammar.searchesFunctions()) {
            for (int i = 0; i < invocation.args().size(); i++) {
                if (invocation.args().get(i) instanceof Val.Fn fn) {
                    search(fn, i, followed.contains(i), invocation, frame, at, depth + 1, states, out, visiting, arguments);
                }
            }
        }
        // Its other arguments that are or hold a traced value are given to the library method, which may do anything with them.
        handedArguments(invocation, states, grammar.searchesFunctions() ? functions(invocation) : Set.of(), depth, out);
        if (next != null) {
            call.result().ifPresent(value -> states.put(value, next.madeBy(at)));
        }
    }

    /**
     * Whether a customizer is library code given only constants: a static library method's result
     * ({@code Customizer.withDefaults()}), with no traced value in it. The library calls it with the configurer; library
     * code doesn't keep application values.
     */
    private boolean libraryConstant(Val value) {
        return value instanceof Val.Call made && made.receiver().isEmpty() && made.args().isEmpty()
                && index.origin(made.method().owner()) != Origin.APPLICATION && index.origin(made.method().owner()) != Origin.MISSING;
    }

    /** The indexes of {@code invocation}'s function arguments. */
    private static Set<Integer> functions(Invocation invocation) {
        Set<Integer> functions = new HashSet<>();
        for (int i = 0; i < invocation.args().size(); i++) {
            if (invocation.args().get(i) instanceof Val.Fn) {
                functions.add(i);
            }
        }
        return functions;
    }

    /** {@link #handed}, for a call on a traced value: its receiver is the call's own, not one it is handed. */
    private void handedArguments(Invocation invocation, Map<Val, Frame<S>> states, Set<Integer> skip, int depth, List<Trace.Step<S, E>> out) {
        List<Frame<S>> given = new ArrayList<>();
        for (int i = 0; i < invocation.args().size(); i++) {
            if (!skip.contains(i)) {
                held(invocation.args().get(i), states).forEach(frame -> addOnce(given, frame));
            }
        }
        given.forEach(frame -> handedStep(frame, invocation, depth, out));
    }

    /**
     * Whether the tracer can follow {@code fn}, given to a call the grammar doesn't recognise, at {@code depth}: an
     * application method with code, not one the trace is already in, within the nesting bound; or a method reference
     * to an instance method that captures nothing ({@code Registry::anyRequest}), applied to the parameter.
     */
    private boolean searchable(Val.Fn fn, int depth, Path visiting) {
        if (depth > maxNesting) {
            return false;
        }
        boolean instance = fn.kind() != Expr.RefKind.STATIC;
        Optional<MethodInfo> impl = index.hierarchy().resolve(fn.impl().owner(), fn.impl().key());
        if (impl.isPresent() && impl.get().hasCode() && index.origin(fn.impl().owner()) == Origin.APPLICATION) {
            return !visiting.contains(fn.impl());
        }
        return instance && fn.captured().isEmpty() && index.origin(fn.impl().owner()) != Origin.APPLICATION;
    }

    /**
     * A function given to a call the grammar doesn't recognise (step {@code at}, made on {@code receiver}'s value), for
     * a grammar that searches them: {@code requiresChannel(c -> ..)}, kept. Its parameter is what the call would have
     * returned had it taken no function ({@link #parameterFrame}): the receiver's state for a parameter of the
     * receiver's type, else opaque in a scope nested in the receiver's, so {@code c.and()} returns to the HttpSecurity,
     * and a matcher set on it after is read. An opaque parameter is only searched: no candidate recognises its calls,
     * so {@code frameOptions(f -> f.disable())} reads no {@code Disable} by a guess, and leaves its chain as it was;
     * its calls are steps, so one that may set the chain's matcher is seen. A traced value it captured is that value
     * here. A method reference that captures nothing is applied to the parameter, as a customizer's is. One the tracer
     * can't follow (past the nesting bound: {@link Outcome#CUT CUT}; else {@link Outcome#HANDED HANDED}) may be given
     * the chain, which is then partial.
     */
    private void search(Val.Fn fn, int argument, boolean searchable, Invocation call, Frame<S> receiver, int at, int depth, Map<Val, Frame<S>> outer,
            List<Trace.Step<S, E>> out, Path visiting, Arguments arguments) {
        if (!searchable) {
            if (depth > maxNesting) {
                out.add(new Trace.Step<>(out.size(), receiver.root(), at, depth, Outcome.CUT, receiver.states(), fn.impl().name(), List.of(fn),
                        Optional.empty(), List.of(), call.site()));
            } else {
                handedStep(receiver, call, depth - 1, out);
            }
            List<Frame<S>> captured = new ArrayList<>();
            held(fn, outer).stream().filter(frame -> frame != receiver).forEach(frame -> addOnce(captured, frame));
            captured.forEach(frame -> handedStep(frame, call, depth - 1, out));
            return;
        }
        boolean instance = fn.kind() != Expr.RefKind.STATIC;
        int parameter = fn.captured().size() - (instance ? 1 : 0);
        List<JvmType> parameters = JvmType.parameters(fn.impl().descriptor());
        TypeName erasure = parameter >= 0 && parameter < parameters.size() && parameters.get(parameter) instanceof JvmType.Reference reference
                ? reference.name() : TypeName.OBJECT;
        boolean application = index.origin(fn.impl().owner()) == Origin.APPLICATION;
        if (application && parameter < 0) {
            handedStep(receiver, call, depth - 1, out); // an unbound method reference: the value is its this
            return;
        }
        StaticType type = application ? parameterType(call, receiver, argument, fn, erasure)
                : StaticType.of(fn.impl().owner());
        Frame<S> frame = parameterFrame(receiver, at, type, call);
        if (frame == null) {
            handedStep(receiver, call, depth - 1, out);
            return;
        }
        if (!application) {
            // A method reference such as Registry::anyRequest, applied to the parameter: a call on it.
            Invocation applied = new Invocation(call.site(), Expr.InvokeKind.VIRTUAL, fn.impl(), Optional.of(new Val.Param(0, Optional.empty())),
                    List.of());
            Optional<Match<S, E>> match = frame.opaque() ? Optional.empty() : match(frame.states(), applied);
            Optional<E> effect = match.flatMap(found -> found.transition().effectOf(call(applied, arguments)));
            out.add(new Trace.Step<>(out.size(), frame.root(), at, depth, match.isPresent() ? Outcome.RECOGNISED : Outcome.KEPT, frame.states(),
                    fn.impl().name(), List.of(), effect, List.of(), call.site(), List.of(), List.of(), Optional.of(fn.impl())));
            return;
        }
        if (!visiting.enter(fn.impl())) {
            return;
        }
        Optional<Flow> analysed = summaries.analyze(fn.impl());
        if (analysed.isEmpty()) {
            handedStep(receiver, call, depth - 1, out);
        } else {
            Map<Val, Frame<S>> states = new HashMap<>();
            states.put(parameterValue(analysed.get(), parameter), frame);
            captured(fn, analysed.get(), outer, states, call, depth - 1, out);
            walk(analysed.get(), states, depth, out, visiting, arguments.lambda(fn));
        }
        visiting.leave(fn.impl());
    }

    /**
     * What a followed function captured that is traced ({@code outer}: the states where it was made) is that value
     * inside it too, as the parameter javac passes it in:
     * {@code authorizeHttpRequests(a -> { http.securityMatcher(..); .. })} sets this chain's matcher, rather than
     * {@code http} in the lambda starting a chain of its own. A captured value that only holds one (an object made with
     * it) is handed to the function ({@link Outcome#HANDED HANDED}).
     */
    private void captured(Val.Fn fn, Flow flow, Map<Val, Frame<S>> outer, Map<Val, Frame<S>> states, Invocation call, int depth,
            List<Trace.Step<S, E>> out) {
        int first = fn.kind() != Expr.RefKind.STATIC ? 1 : 0;
        // The receiver of a bound method reference (or a lambda's this) is the target's this, which isn't traced there: a
        // value of a chain it is or holds is handed to it (requiresChannel(rules::configure)).
        for (int k = 0; k < first && k < fn.captured().size(); k++) {
            held(fn.captured().get(k), outer).forEach(held -> handedStep(held, call, depth, out));
        }
        for (int k = first; k < fn.captured().size(); k++) {
            Frame<S> captured = outer.get(fn.captured().get(k));
            if (captured != null) {
                states.putIfAbsent(parameterValue(flow, k - first), captured);
            } else {
                held(fn.captured().get(k), outer).forEach(held -> handedStep(held, call, depth, out));
            }
        }
    }

    /**
     * The value a function given to an unrecognised call (step {@code at}) is called with, of {@code type}: what the
     * call would have returned had it taken no function. On an opaque value, still opaque, past one more call. Else by
     * the receiver's state's policy: keepSelf keeps the state where {@code type} is the receiver's ({@link #returnsSelf}),
     * and is its other policy otherwise; keep keeps it; opaque is opaque in its candidates, searched only
     * ({@link Frame#searched}). Null for drop: not followed.
     */
    private Frame<S> parameterFrame(Frame<S> receiver, int at, StaticType type, Invocation call) {
        if (receiver.opaque()) {
            List<Integer> skipped = new ArrayList<>(receiver.skipped());
            skipped.add(at);
            return new Frame<>(receiver.states(), receiver.parent(), receiver.root(), at, type, skipped, true);
        }
        Unrecognised<S> policy = grammar.unrecognised(receiver.states().iterator().next());
        if (policy instanceof Unrecognised.KeepSelf<S> keepSelf) {
            policy = returnsSelf(call, receiver, type) ? Unrecognised.keep() : keepSelf.otherwise();
        }
        return switch (policy) {
            case Unrecognised.KeepSelf<S> never -> throw new IllegalStateException("keepSelf was resolved above");
            case Unrecognised.Keep<S> keep -> new Frame<>(receiver.states(), receiver.parent(), receiver.root(), at, type);
            case Unrecognised.Drop<S> drop -> null;
            case Unrecognised.Opaque<S> opaque -> new Frame<>(opaque.candidates(), opaque.nested() ? receiver : receiver.parent(), receiver.root(),
                    at, type, List.of(at), true);
        };
    }

    /**
     * Why the parts of {@code read}'s arguments the code doesn't fix aren't, for those the grammar shows of the effect:
     * a part its readings read ({@link Grammar#reads}: {@code patterns} reads {@code requestMatchers(path)}'s path,
     * {@code url} the {@code id} in {@code "/users/" + id}), or one fixing which would change them
     * ({@link Grammar#readings}, comparing the effect made with every unfixed part read as a placeholder constant to
     * the one made with all but this one so, which also finds a reading of a value the effect works out when it is
     * made). A part nothing shows (a URI variable the template keeps as {@code {id}}) isn't reported, so its chain
     * stays complete.
     */
    private List<String> reported(Transition<S, E> transition, Call read, Optional<E> effect) {
        Map<String, Val> parts = read.unfixedParts();
        if (parts.isEmpty() || effect.isEmpty()) {
            return List.copyOf(parts.keySet());
        }
        Map<Val, Val> placeholders = new LinkedHashMap<>();
        for (Val part : parts.values()) {
            placeholders.putIfAbsent(part, Val.Const.of("\0fixed " + placeholders.size()));
        }
        Object allFixed = transition.effectOf(read.fixing(placeholders)).map(grammar::readings).orElse(null);
        List<String> reported = new ArrayList<>();
        for (Map.Entry<String, Val> part : parts.entrySet()) {
            Map<Val, Val> others = new LinkedHashMap<>(placeholders);
            others.remove(part.getValue());
            Object allButThis = transition.effectOf(read.fixing(others)).map(grammar::readings).orElse(null);
            if (grammar.reads(effect.get(), part.getValue()) || !java.util.Objects.equals(allFixed, allButThis)) {
                reported.add(part.getKey());
            }
        }
        return reported;
    }

    /** The type {@code invocation} returns when called on {@code receiver}'s value, bound from the generic signatures. */
    private StaticType returned(Invocation invocation, Frame<S> receiver) {
        return StaticType.returnedBy(index, invocation.method(), Optional.of(receiver.type()), invocation.args());
    }

    /**
     * Whether a call returns the type of the value it was called on: {@code returned}, bound from the generic
     * signatures, is the call's owner (javac's qualifying type) or the receiver's type, or a supertype of the owner,
     * which a method declared to return an interface its builder implements is. A builder's {@code B} is bound to the
     * builder itself, a configurer's {@code H} to HttpSecurity, and {@code getSharedObject(X.class)} to X. {@code Object}
     * doesn't count: it is what a type variable nothing binds erases to. UNKNOWN (a missing class) doesn't either.
     */
    private boolean returnsSelf(Invocation invocation, Frame<S> receiver, StaticType returned) {
        if (returned.name().equals(TypeName.OBJECT)) {
            return false;
        }
        TypeName owner = invocation.method().owner();
        return owner.equals(returned.name()) || receiver.type().name().equals(returned.name())
                || index.hierarchy().isSubtype(owner, returned.name()) == Tri.TRUE;
    }

    /**
     * The frame an opaque value's call returns to: one it is nested in, whose value's type the call returns
     * ({@code frameOptions().sameOrigin()} returns {@code headers()}' configurer). The innermost frame of exactly that
     * type, else the innermost whose type is a subtype of it: a raw type's, or a type variable's bound where nothing bound
     * it. None when the call returns {@code Object}, which says nothing, or may return the opaque value itself
     * ({@link #returnsSelf}).
     */
    private Optional<Frame<S>> returnsTo(Frame<S> frame, Invocation invocation, StaticType returned) {
        if (returned.name().equals(TypeName.OBJECT) || returnsSelf(invocation, frame, returned)) {
            return Optional.empty();
        }
        for (Frame<S> enclosing = frame.parent(); enclosing != null; enclosing = enclosing.parent()) {
            if (enclosing.type().name().equals(returned.name())) {
                return Optional.of(enclosing);
            }
        }
        for (Frame<S> enclosing = frame.parent(); enclosing != null; enclosing = enclosing.parent()) {
            if (!enclosing.type().name().equals(TypeName.OBJECT) && index.hierarchy().isSubtype(enclosing.type().name(), returned.name()) == Tri.TRUE) {
                return Optional.of(enclosing);
            }
        }
        return Optional.empty();
    }

    /**
     * A customizer argument (argument {@code argument} of {@code call}, made on {@code receiver}'s value): a lambda whose
     * parameter is in {@code state}, or a method reference applied to it. The customizing call (step {@code customizer})
     * is the receiver of the calls made on the parameter. The values the lambda captured are its first parameters, read
     * through {@code arguments}, the parameters of the method making the call.
     */
    private void customize(int argument, S state, Invocation call, Frame<S> receiver, int customizer, int depth, Map<Val, Frame<S>> outer,
            List<Trace.Step<S, E>> out, Path visiting, Arguments arguments) {
        if (!(call.args().get(argument) instanceof Val.Fn fn)) {
            // A customizer the trace can't follow (a field, as in authorizeHttpRequests(this.rules), a parameter, an
            // application object): the library calls it with the configurer, so the chain is handed to it.
            // Customizer.withDefaults() and the like, library code given nothing, are not.
            if (!libraryConstant(call.args().get(argument))) {
                handedStep(receiver, call, depth - 1, out);
            }
            return;
        }
        int root = receiver.root();
        if (depth > maxNesting) {
            out.add(new Trace.Step<>(out.size(), root, customizer, depth, Outcome.CUT, EnumSet.of(state), fn.impl().name(), List.of(fn),
                    Optional.empty(), List.of(), call.site()));
            return;
        }
        boolean instance = fn.kind() != Expr.RefKind.STATIC;
        Optional<MethodInfo> impl = index.hierarchy().resolve(fn.impl().owner(), fn.impl().key());
        boolean application = impl.isPresent() && impl.get().hasCode() && index.origin(fn.impl().owner()) == Origin.APPLICATION;
        int parameter = fn.captured().size() - (instance ? 1 : 0);
        if (application && (parameter < 0 || !visiting.enter(fn.impl()))) {
            // An unbound method reference to an application method (MyDsl::enable: the customized value is its this), or a
            // cycle: not followed, so handed.
            handedStep(receiver, call, depth - 1, out);
            List<Frame<S>> held = new ArrayList<>();
            held(fn, outer).stream().filter(frame -> frame != receiver).forEach(frame -> addOnce(held, frame));
            held.forEach(frame -> handedStep(frame, call, depth - 1, out));
            return;
        }
        if (application) {
            List<JvmType> parameters = JvmType.parameters(fn.impl().descriptor());
            TypeName erasure = parameter < parameters.size() && parameters.get(parameter) instanceof JvmType.Reference reference ? reference.name()
                    : TypeName.OBJECT;
            StaticType type = parameterType(call, receiver, argument, fn, erasure);
            summaries.analyze(fn.impl()).ifPresent(flow -> {
                Map<Val, Frame<S>> states = new HashMap<>();
                states.put(parameterValue(flow, parameter), new Frame<>(EnumSet.of(state), null, root, customizer, type));
                captured(fn, flow, outer, states, call, depth - 1, out);
                walk(flow, states, depth, out, visiting, arguments.lambda(fn));
            });
            visiting.leave(fn.impl());
            return;
        }
        if (instance && fn.captured().isEmpty() && index.origin(fn.impl().owner()) != Origin.APPLICATION) {
            // A method reference such as AbstractHttpConfigurer::disable, applied to the customized object. Its result
            // goes back to the library, so an unrecognised one loses nothing here.
            Invocation applied = new Invocation(call.site(), Expr.InvokeKind.VIRTUAL, fn.impl(), Optional.of(new Val.Param(0, Optional.empty())),
                    List.of());
            Optional<Match<S, E>> match = match(EnumSet.of(state), applied);
            Optional<E> effect = match.flatMap(found -> found.transition().effectOf(call(applied, arguments)));
            out.add(new Trace.Step<>(out.size(), root, customizer, depth, match.isPresent() ? Outcome.RECOGNISED : Outcome.KEPT,
                    EnumSet.of(state), fn.impl().name(), List.of(), effect, List.of(), call.site(), List.of(), List.of(), Optional.of(fn.impl())));
        }
    }

    /**
     * The type of a customizer lambda's parameter: the customizing method's parameter, bound on the receiver's type, is a
     * {@code Customizer<T>} with {@code T} bound ({@code AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry}),
     * where the lambda's own method has only the erasure. The erasure when that can't be read, or isn't the lambda's.
     */
    private StaticType parameterType(Invocation call, Frame<S> receiver, int argument, Val.Fn fn, TypeName erasure) {
        Optional<GenericType.Declared> bound = StaticType.parameterOf(index, call.method(), Optional.of(receiver.type()), call.args(), argument)
                .flatMap(passedAs -> StaticType.functionParameter(index, passedAs, fn.method(), 0))
                .filter(type -> type.name().equals(erasure) || index.hierarchy().isSubtype(type.name(), erasure) == Tri.TRUE);
        return bound.map(StaticType::of).orElse(StaticType.of(erasure));
    }

    private static Val parameterValue(Flow flow, int index) {
        return flow.values().values().stream().filter(value -> value instanceof Val.Param param && param.index() == index).findFirst()
                .orElse(new Val.Param(index, Optional.empty()));
    }

    /**
     * A traced value passed to an application method (a helper): follow it in, as the parameter it becomes, in the same
     * scope, so the helper's steps are this chain's, in call order. A value of a root type that nothing was called on
     * yet enters the grammar here, as the first call on it would make it: {@code configure(http).build()}, where the
     * helper is the first thing done with {@code http}. What the helper returns, when it is a traced value
     * ({@code return http.securityMatcher(..)}), goes on in the chain where the call returned it. Past the nesting
     * bound the trace records a {@link Outcome#CUT CUT} step for each traced argument instead, which makes the chain
     * partial. A helper is followed again from each caller: two beans calling one helper each have its steps, and each
     * has its own values for the helper's parameters ({@link Arguments#call}: what this call passes).
     *
     * <p>A traced value the call is given but isn't followed with is {@link Outcome#HANDED HANDED}: passed
     * to a library method, to an interface method, to a method the scan has no code for, or held in another value (a
     * lambda capturing it, an object made with it, an array of it) given to any call. A value of a root type nothing was
     * called on yet enters the grammar first, so {@code applyDefaultSecurity(http); http.formLogin(..)} is one partial
     * chain. Like a {@link Outcome#DROPPED DROPPED} step, it makes the chain partial in every kind.
     */
    private void followIntoHelper(CallFact call, Flow caller, Map<Val, Frame<S>> states, int depth, List<Trace.Step<S, E>> out,
            Path visiting, Arguments arguments) {
        Invocation invocation = call.invocation();
        // A parameter of a root type that a lambda or object given here holds, before anything was called on it, enters the
        // grammar here, so it is handed below (Runnable later = () -> http..; lib.run(later)).
        enterHeld(invocation, caller, states, depth, out);
        // The arguments already traced, those of a root type that may enter the grammar here, and the values that hold a
        // traced value without being one (the receiver included).
        List<JvmType> parameters = JvmType.parameters(invocation.method().descriptor());
        Map<Integer, Frame<S>> passed = new TreeMap<>();
        Map<Integer, S> entering = new TreeMap<>();
        boolean holds = invocation.receiver().map(receiver -> !held(receiver, states).isEmpty()).orElse(false);
        for (int i = 0; i < invocation.args().size(); i++) {
            Frame<S> frame = states.get(invocation.args().get(i));
            if (frame != null) {
                passed.put(i, frame);
            } else if (i < parameters.size() && parameters.get(i) instanceof JvmType.Reference type) {
                int at = i;
                root(type.name()).ifPresent(state -> entering.put(at, state));
                holds |= !entering.containsKey(i) && !held(invocation.args().get(i), states).isEmpty();
            } else {
                holds |= !held(invocation.args().get(i), states).isEmpty();
            }
        }
        if (passed.isEmpty() && entering.isEmpty() && !holds) {
            return;
        }
        Optional<MethodInfo> target = invocation.kind() == Expr.InvokeKind.INTERFACE ? Optional.empty()
                : index.hierarchy().resolve(invocation.method().owner(), invocation.method().key());
        if (target.isEmpty() || !target.get().hasCode() || index.origin(target.get().ref().owner()) != Origin.APPLICATION) {
            // Code the tracer doesn't follow: every traced value it is given is handed to it.
            entering.forEach((i, state) -> {
                if (!states.containsKey(invocation.args().get(i))) {
                    enter(invocation.args().get(i), (JvmType.Reference) parameters.get(i), state, invocation, depth, states, out);
                }
            });
            handed(invocation, states, Set.of(), depth, out);
            return;
        }
        if (passed.isEmpty() && entering.isEmpty()) {
            handed(invocation, states, Set.of(), depth, out);
            return;
        }
        if (depth >= maxNesting || !visiting.contains(target.get().ref())) {
            entering.forEach((i, state) -> {
                Frame<S> entered = states.get(invocation.args().get(i)); // the same value passed twice enters once
                passed.put(i, entered != null ? entered
                        : enter(invocation.args().get(i), (JvmType.Reference) parameters.get(i), state, invocation, depth, states, out));
            });
        }
        // What the helper is given as a value it follows; anything else holding a traced value is handed to it.
        handed(invocation, states, passed.keySet(), depth, out);
        if (passed.isEmpty()) {
            return;
        }
        if (depth >= maxNesting) {
            passed.forEach((i, frame) -> out.add(new Trace.Step<>(out.size(), frame.root(), frame.producer(), depth + 1, Outcome.CUT,
                    frame.states(), invocation.method().name(), List.of(invocation.args().get(i)), Optional.empty(), List.of(),
                    invocation.site())));
            return;
        }
        if (!visiting.enter(target.get().ref())) {
            // A cycle: the helper is being traced further up, with the values it had there, not these.
            passed.values().stream().distinct().forEach(frame -> handedStep(frame, invocation, depth, out));
            return;
        }
        Optional<Flow> analysed = summaries.analyze(target.get().ref());
        if (analysed.isEmpty()) {
            visiting.leave(target.get().ref());
            Map<Integer, Frame<S>> lost = passed;
            lost.forEach((i, frame) -> handedStep(frame, invocation, depth, out));
            return;
        }
        Flow flow = analysed.get();
        Map<Val, Frame<S>> inner = new HashMap<>();
        passed.forEach((i, frame) -> inner.put(parameterValue(flow, i), frame));
        walk(flow, inner, depth + 1, out, visiting, arguments.call(target.get().ref(), invocation.args()));
        // A traced value the helper returns is the call's result here, in the state the helper left it in.
        Frame<S> returned = flow.returned().map(inner::get).orElse(null);
        if (returned != null) {
            call.result().ifPresent(result -> states.put(result, returned));
        }
        visiting.leave(target.get().ref());
    }

    /**
     * A traced value this method writes into an object or array it didn't allocate is {@link Outcome#HANDED HANDED} at
     * the write: a field of a parameter's object ({@code holder.http = http}), of {@code this}
     * ({@code this.http = http}), of an object read from a field or returned by a call, a static field, or an element
     * of such an array. Code the tracer doesn't follow may read it there (the caller that gave the holder, a library,
     * the next method called on {@code this}, a lambda that captured the holder), so the chain is partial in every
     * kind, as for a call given it, and {@code TRACE_HANDED} names the write. What a write into an object the method
     * allocated stores is read through the heap instead ({@link #held}).
     *
     * <p>The write is the method's own {@code putfield}, {@code putstatic} or {@code aastore}, on a path that can run. A
     * write a call makes is that call's: a followed helper's walk finds it there, and a call the tracer doesn't follow
     * hands what it is given already. A parameter of a root type nothing was called on yet enters the grammar at the
     * write, so {@code this.http = http} alone is a partial chain.
     *
     * <ul>
     *   <li>The step names the field written as its {@code call} ({@code "EscapesConfig.http"}; {@code "[]"} for an
     *       array element), with the object and the value as its {@code args}, and no {@code called} method: a
     *       {@code HANDED} step like any other, so a consumer of {@code HANDED} needs no new outcome to read it.</li>
     *   <li>A field javac makes for an anonymous or local class's capture ({@code val$http}) isn't a write that hands:
     *       the object's maker hands the chain wherever the object goes. Handing there too would add a second chain of
     *       the class's constructor, {@code HANDED} at once (a {@code TRACE_HANDED} more per such class).</li>
     *   <li>A constructor's write into {@code this} hands, like any method's: {@code Clients}' constructor's
     *       {@code this.restTemplate = builder.rootUri(..).build()} is a {@code HANDED} client step. Reading a
     *       constructor's writes into {@code this} as the object's making (its maker holds it) would hide a chain the
     *       constructor of a bean Spring makes stores. A statement shows the {@code TRACE_HANDED} only where it reads
     *       the chain's grammar ({@code GrammarFacts}).</li>
     * </ul>
     */
    private void writes(Flow flow, Map<Val, Frame<S>> states, int depth, List<Trace.Step<S, E>> out) {
        for (Block block : flow.body().blocks()) {
            if (!flow.reachable().contains(block.id())) {
                continue;
            }
            for (Stmt statement : block.statements()) {
                Site site = new Site(flow.body().method(), statement.bci(), statement.line());
                switch (statement) {
                    case Stmt.PutField put -> {
                        Optional<Val> base = flow.value(put.base());
                        Optional<Val> value = flow.value(put.value());
                        if (base.isPresent() && value.isPresent() && !allocated(base.get(), flow.body().method()) && !synthetic(put.field())) {
                            written(value.get(), put.field().owner().simpleName() + "." + put.field().name(), List.of(base.get(), value.get()), site,
                                    flow, states, depth, out);
                        }
                    }
                    case Stmt.PutStatic put -> flow.value(put.value()).ifPresent(value -> written(value,
                            put.field().owner().simpleName() + "." + put.field().name(), List.of(value), site, flow, states, depth, out));
                    case Stmt.ArrayPut put -> {
                        Optional<Val> array = flow.value(put.array());
                        Optional<Val> value = flow.value(put.value());
                        if (array.isPresent() && value.isPresent() && !allocated(array.get(), flow.body().method())) {
                            written(value.get(), "[]", List.of(array.get(), value.get()), site, flow, states, depth, out);
                        }
                    }
                    default -> {
                    }
                }
            }
            if (block.terminator() instanceof Terminator.Throw thrown) {
                Site site = new Site(flow.body().method(), thrown.bci(), thrown.line());
                flow.value(thrown.exception()).ifPresent(value -> written(value, THROW, List.of(value), site, flow, states, depth, out));
            }
        }
    }

    /**
     * The {@code call} of the {@link Outcome#HANDED HANDED} step at a {@code throw} of a value that is or holds a
     * traced value: a throw is an escape and a hand-off, so a chain it holds is handed at the throw:
     * {@code HEx e = new HEx(); e.http = http; throw e;}, {@code throw new HoldEx(http)}. The code that catches it,
     * here or in a caller, reads it as a caught value the tracer doesn't name, so what it does with the chain
     * ({@code caught.http.securityMatcher("/b/**")}) isn't this chain's, and the chain is partial in every kind. Its
     * {@code args} are the thrown value. Every throw hands, a local catch included: following the thrown value into a
     * handler in the same method would need the caught value to be the thrown one, which isn't sound where a call in
     * the {@code try} may throw the same type, and the dataflow reads a caught value as opaque.
     */
    public static final String THROW = "throw";

    /**
     * Whether {@code field} is one javac makes for what an anonymous or local class captured ({@code val$http},
     * {@code this$0}): its constructor's write is the object's making, which its maker already accounts for, as an
     * object made with the value (handed wherever it goes).
     */
    private boolean synthetic(dev.crain.bjteprobe.code.ir.FieldRef field) {
        return index.type(field.owner()).flatMap(type -> type.field(field.name()))
                .filter(info -> info.is(java.lang.reflect.AccessFlag.SYNTHETIC)).isPresent();
    }

    /**
     * Whether every object or array {@code value} may be was allocated by {@code method} itself: not one a callee or a
     * constructor made, which it may have registered elsewhere ({@code Holder h = make(); h.http = http}, where
     * {@code make()} also stores {@code h} in a static).
     */
    private static boolean allocated(Val value, MethodRef method) {
        return switch (value) {
            case Val.Obj made -> made.site().method().equals(method);
            case Val.ArrayOf made -> made.site().method().equals(method);
            case Val.OneOf options -> options.options().stream().allMatch(option -> allocated(option, method));
            default -> false;
        };
    }

    /** A {@link Outcome#HANDED HANDED} step at a write into {@code place} for each traced value {@code value} is or holds. */
    private void written(Val value, String place, List<Val> args, Site site, Flow flow, Map<Val, Frame<S>> states, int depth,
            List<Trace.Step<S, E>> out) {
        List<JvmType> parameters = JvmType.parameters(flow.body().method().descriptor());
        List<Val.Param> inside = new ArrayList<>();
        if (value instanceof Val.Param param) {
            inside.add(param);
        }
        params(value, flow.objects(), inside, new HashSet<>(), 0, true);
        for (Val.Param param : inside) {
            if (!states.containsKey(param) && param.index() >= 0 && param.index() < parameters.size()
                    && parameters.get(param.index()) instanceof JvmType.Reference type) {
                root(type.name()).ifPresent(state -> {
                    int at = out.size();
                    states.put(param, new Frame<>(EnumSet.of(state), null, at, at, StaticType.of(type.name())));
                    out.add(new Trace.Step<>(at, at, Trace.Step.NO_RECEIVER, depth, Outcome.ROOT, EnumSet.of(state), "", List.of(param),
                            Optional.empty(), List.of(), site));
                });
            }
        }
        List<Frame<S>> given = new ArrayList<>();
        held(value, states).forEach(frame -> addOnce(given, frame));
        for (Frame<S> frame : given) {
            out.add(new Trace.Step<>(out.size(), frame.root(), frame.producer(), depth, Outcome.HANDED, frame.states(), place, args, Optional.empty(),
                    List.of(), site, List.of(), List.of(), Optional.empty()));
        }
    }

    /**
     * The parameters of {@code caller} of a root type that {@code invocation}'s receiver or arguments hold inside another
     * value (a lambda's capture, an object's constructor argument, an array element), not traced yet: each enters the
     * grammar here (a {@code ROOT} step), so {@link #handed} sees it.
     */
    private void enterHeld(Invocation invocation, Flow caller, Map<Val, Frame<S>> states, int depth, List<Trace.Step<S, E>> out) {
        List<Val> values = new ArrayList<>(invocation.args());
        invocation.receiver().ifPresent(values::add);
        List<JvmType> parameters = JvmType.parameters(caller.body().method().descriptor());
        for (Val value : values) {
            List<Val.Param> inside = new ArrayList<>();
            params(value, caller.objects(), inside, new HashSet<>(), 0, true);
            for (Val.Param param : inside) {
                if (!states.containsKey(param) && param.index() >= 0 && param.index() < parameters.size()
                        && parameters.get(param.index()) instanceof JvmType.Reference type) {
                    root(type.name()).ifPresent(state -> enter(param, type, state, invocation, depth, states, out));
                }
            }
        }
    }

    /**
     * The parameters {@code value} holds inside another value (not {@code value} itself, at the top), what was stored
     * into an object it allocated included ({@code heap}, as {@link #held} reads it).
     */
    private static void params(Val value, SortedMap<Site, SortedMap<String, Val>> heap, List<Val.Param> found, Set<Site> opened, int depth,
            boolean top) {
        if (value instanceof Val.Param param) {
            if (!top) {
                found.add(param);
            }
            return;
        }
        if (depth > HELD_DEPTH) {
            return;
        }
        switch (value) {
            case Val.Obj made -> {
                made.args().forEach(arg -> params(arg, heap, found, opened, depth + 1, false));
                stored(made, heap, opened).forEach(field -> params(field, heap, found, opened, depth + 1, false));
            }
            case Val.Fn fn -> fn.captured().forEach(captured -> params(captured, heap, found, opened, depth + 1, false));
            case Val.ArrayOf array -> {
                array.elements().values().forEach(element -> params(element, heap, found, opened, depth + 1, false));
                array.anyIndex().ifPresent(element -> params(element, heap, found, opened, depth + 1, false));
            }
            case Val.OneOf options -> options.options().forEach(option -> params(option, heap, found, opened, depth + 1, false));
            // What the dataflow merged past its bounds keeps its sources: a parameter among them may be in it.
            case Val.Opaque opaque -> opaque.sources().forEach(source -> {
                if (source instanceof Source.Param param) {
                    found.add(new Val.Param(param.index(), param.name()));
                }
            });
            case Val.Container container -> {
                container.key().ifPresent(key -> params(key, heap, found, opened, depth + 1, false));
                container.element().ifPresent(element -> params(element, heap, found, opened, depth + 1, false));
            }
            default -> {
            }
        }
    }

    /**
     * A {@link Outcome#HANDED HANDED} step for each traced value {@code invocation} is given other than as one of the
     * {@code followed} arguments: an argument that is one, or holds one ({@link #held}), and a receiver that holds one.
     * One step per value, however often it is given.
     */
    private void handed(Invocation invocation, Map<Val, Frame<S>> states, Set<Integer> followed, int depth, List<Trace.Step<S, E>> out) {
        List<Frame<S>> given = new ArrayList<>();
        List<Frame<S>> inArguments = new ArrayList<>();
        invocation.receiver().ifPresent(receiver -> held(receiver, states).forEach(frame -> addOnce(given, frame)));
        for (int i = 0; i < invocation.args().size(); i++) {
            if (!followed.contains(i)) {
                held(invocation.args().get(i), states).forEach(frame -> {
                    addOnce(given, frame);
                    addOnce(inArguments, frame);
                });
            }
        }
        // A value only the receiver holds (a map given the chain, whose entrySet() is called) names the receiver.
        given.forEach(frame -> handedStep(frame, invocation, depth, out, inArguments.contains(frame) ? Optional.empty()
                : invocation.receiver().filter(receiver -> states.get(receiver) != frame)));
    }

    private void handedStep(Frame<S> frame, Invocation invocation, int depth, List<Trace.Step<S, E>> out) {
        handedStep(frame, invocation, depth, out, Optional.empty());
    }

    /** @param holder the call's receiver, where the handed value is in it and in none of the arguments */
    private void handedStep(Frame<S> frame, Invocation invocation, int depth, List<Trace.Step<S, E>> out, Optional<Val> holder) {
        out.add(new Trace.Step<>(out.size(), frame.root(), frame.producer(), depth, Outcome.HANDED, frame.states(), invocation.method().name(),
                invocation.args(), Optional.empty(), List.of(), invocation.site(), List.of(), List.of(), Optional.of(invocation.method()), List.of(),
                holder));
    }

    private static <T> void addOnce(List<T> values, T value) {
        for (T known : values) {
            if (known == value) {
                return;
            }
        }
        values.add(value);
    }

    /**
     * The traced values {@code value} is or holds: itself, where it is traced; else what an object was made with, what
     * was stored into an object the method allocated after it was made, what a lambda captured, an array's elements, a
     * value's options, a container's key and element, as deep as they go. Not a call's receiver or arguments: its result
     * is another value ({@code http.build()} is the filter chain), traced or not on its own.
     *
     * <p>What was stored is the heap's, since a mutable object that holds the chain hands it: a collection's
     * {@code add}/{@code put} (its {@code []} and {@code [key]} pseudo-fields,
     * {@link dev.crain.bjteprobe.dataflow.Containers}), a setter, a field write, made by this method or reported by a
     * callee's summary, so {@code chains = new ArrayList<>(); chains.add(http); library.configureAll(chains)} hands
     * {@code http}, wherever the list goes: to a call the tracer doesn't follow, as a lambda's capture, or inside
     * another holder. The heap is the walked method's ({@link Flow#objects}), read where {@code value} is an object it
     * allocated; each object is opened once per question, so a holder that holds itself is read once.
     */
    private List<Frame<S>> held(Val value, Map<Val, Frame<S>> states) {
        List<Frame<S>> found = new ArrayList<>();
        if (!states.isEmpty()) {
            held(value, states, heaps.getOrDefault(states, EMPTY_HEAP), found, new HashSet<>(), 0);
        }
        return found;
    }

    /**
     * The traced values an opaque value may be: those whose every source is among its sources. The dataflow keeps the
     * sources of what it merges past its bounds ({@code Dataflow.MAX_OPTIONS} alternatives, or widened), so a list that
     * was given the chain and eight other values, or a widened one, still holds it, rather than hiding the chain and
     * reading as complete.
     */
    private void merged(Val.Opaque opaque, Map<Val, Frame<S>> states, List<Frame<S>> found) {
        if (opaque.sources().isEmpty()) {
            return;
        }
        for (Map.Entry<Val, Frame<S>> traced : states.entrySet()) {
            Set<Source> sources = traced.getKey().sources();
            if (!sources.isEmpty() && opaque.sources().containsAll(sources)) {
                addOnce(found, traced.getValue());
            }
        }
    }

    /** What {@code heap} says was stored into the object {@code made} after it was made, unless it was opened already. */
    private static Collection<Val> stored(Val.Obj made, SortedMap<Site, SortedMap<String, Val>> heap, Set<Site> opened) {
        SortedMap<String, Val> fields = heap.get(made.site());
        return fields == null || !opened.add(made.site()) ? List.of() : fields.values();
    }

    private void held(Val value, Map<Val, Frame<S>> states, SortedMap<Site, SortedMap<String, Val>> heap, List<Frame<S>> found, Set<Site> opened,
            int depth) {
        Frame<S> frame = states.get(value);
        if (frame != null) {
            addOnce(found, frame);
            return;
        }
        if (depth > HELD_DEPTH) {
            return;
        }
        switch (value) {
            case Val.Obj made -> {
                made.args().forEach(arg -> held(arg, states, heap, found, opened, depth + 1));
                stored(made, heap, opened).forEach(field -> held(field, states, heap, found, opened, depth + 1));
            }
            case Val.Fn fn -> fn.captured().forEach(captured -> held(captured, states, heap, found, opened, depth + 1));
            case Val.ArrayOf array -> {
                array.elements().values().forEach(element -> held(element, states, heap, found, opened, depth + 1));
                array.anyIndex().ifPresent(element -> held(element, states, heap, found, opened, depth + 1));
            }
            case Val.OneOf options -> options.options().forEach(option -> held(option, states, heap, found, opened, depth + 1));
            case Val.Opaque opaque -> merged(opaque, states, found);
            case Val.Container container -> {
                container.key().ifPresent(key -> held(key, states, heap, found, opened, depth + 1));
                container.element().ifPresent(element -> held(element, states, heap, found, opened, depth + 1));
            }
            default -> {
            }
        }
    }

    /**
     * A value of a root type ({@code declared}, the helper's parameter type, whose root state is {@code state}), passed to
     * a helper before anything was called on it, entering the grammar at the call: a {@link Outcome#ROOT ROOT} step, as
     * the first call on it would make, so the helper's steps are this method's chain.
     */
    private Frame<S> enter(Val value, JvmType.Reference declared, S state, Invocation invocation, int depth, Map<Val, Frame<S>> states,
            List<Trace.Step<S, E>> out) {
        int at = out.size();
        Frame<S> frame = new Frame<>(EnumSet.of(state), null, at, at, StaticType.of(declared.name()));
        states.put(value, frame);
        out.add(new Trace.Step<>(at, at, Trace.Step.NO_RECEIVER, depth, Outcome.ROOT, EnumSet.of(state), "", List.of(value),
                Optional.empty(), List.of(), invocation.site()));
        return frame;
    }

    /** The state a value of {@code owner} enters the grammar in, if it is (a subtype of) a root type; memoised. */
    private Optional<S> root(TypeName owner) {
        return roots.computeIfAbsent(owner, this::rootOf);
    }

    private Optional<S> rootOf(TypeName owner) {
        for (Map.Entry<Symbol.TypeSym, S> root : grammar.roots().entrySet()) {
            for (String name : resolve(root.getKey()).names()) {
                if (owner.binaryName().equals(name) || index.hierarchy().isSubtype(owner, TypeName.of(name)) == Tri.TRUE) {
                    return Optional.of(root.getValue());
                }
            }
        }
        return Optional.empty();
    }

    /** The first static factory transition whose method matches. */
    private Optional<Transition<S, E>> factory(Invocation invocation) {
        for (Transition<S, E> transition : grammar.transitions()) {
            if (transition.from().isEmpty() && matches(transition.method(), invocation)) {
                return Optional.of(transition);
            }
        }
        return Optional.empty();
    }

    /**
     * The state among {@code states} that recognises the call, with its first matching transition. Empty when none does,
     * or when several states do (an opaque value the call doesn't decide).
     */
    private Optional<Match<S, E>> match(Set<S> states, Invocation invocation) {
        Match<S, E> found = null;
        for (S state : states) {
            for (Transition<S, E> transition : grammar.transitions()) {
                if (transition.from().equals(Optional.of(state)) && matches(transition.method(), invocation)) {
                    if (found != null) {
                        return Optional.empty();
                    }
                    found = new Match<>(state, transition);
                    break;
                }
            }
        }
        return Optional.ofNullable(found);
    }

    /**
     * Whether the grammar models calls of {@code method} and reads their arguments (a transition with an effect matches
     * it): an array given to one stays as it is, for {@link StaticFields}.
     */
    private boolean readsArguments(MethodRef method) {
        for (Transition<S, E> transition : grammar.transitions()) {
            if (transition.effect().isPresent() && matches(transition.method(), method)) {
                return true;
            }
        }
        return false;
    }

    private boolean matches(Symbol.MethodSym method, Invocation invocation) {
        return matches(method, invocation.method());
    }

    private boolean matches(Symbol.MethodSym method, MethodRef called) {
        Resolved names = resolve(method);
        if (names.how() == Resolved.How.ABSENT) {
            return false;
        }
        boolean named = false;
        for (String candidate : names.names()) {
            int paren = candidate.indexOf('(');
            String name = paren < 0 ? candidate : candidate.substring(0, paren);
            if (!name.equals(called.name())) {
                continue;
            }
            if (paren >= 0) {
                String wanted = candidate.substring(paren + 1, candidate.length() - 1).replace(" ", "");
                String actual = String.join(",", JvmType.parameters(called.descriptor()).stream().map(JvmType::render).toList());
                if (!wanted.equals(actual)) {
                    continue;
                }
            }
            named = true;
            break;
        }
        if (!named) {
            return false;
        }
        TypeName owner = called.owner();
        for (String name : resolve(method.owner()).names()) {
            if (owner.binaryName().equals(name) || index.hierarchy().isSubtype(owner, TypeName.of(name)) != Tri.FALSE) {
                return true;
            }
        }
        return false;
    }

    private Call call(Invocation invocation, Arguments arguments) {
        return new Call(invocation, type -> List.copyOf(resolve(type).names()), arguments);
    }

    private Resolved resolve(Symbol symbol) {
        return resolved.computeIfAbsent(symbol, vocabulary::resolve);
    }
}
