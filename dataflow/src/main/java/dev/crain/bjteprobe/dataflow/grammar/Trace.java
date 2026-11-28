package dev.crain.bjteprobe.dataflow.grammar;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The calls a grammar saw in a method, in order: values entering the grammar ({@link Outcome#ROOT}), the calls made on
 * them, and what the grammar made of each. Helpers and customizer lambdas it followed into are one level deeper.
 * Consumers read {@link #effects()} and switch over them; {@link #dropped()} says where the trace stopped following a
 * value, so what came after it there is missing, and {@link #resolvedPast()} which effects rest on calls the grammar
 * didn't recognise.
 *
 * @param entered the helpers and lambdas the trace was followed into, other than {@code method}: those with steps in
 *                it, and a helper that only passes the builder on to another ({@code outer(http)} calling
 *                {@code configure(http, ..)}), which has none
 */
public record Trace<S extends Enum<S>, E extends Effect>(MethodRef method, List<Step<S, E>> steps, Set<MethodRef> entered) {
    public Trace {
        steps = List.copyOf(steps);
        entered = Collections.unmodifiableSet(new java.util.LinkedHashSet<>(entered));
    }

    /** A trace that was followed into the methods its steps are in, and no others. */
    public Trace(MethodRef method, List<Step<S, E>> steps) {
        this(method, steps, steps.stream().map(step -> step.site().method()).filter(site -> !site.equals(method))
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new)));
    }

    /** What the grammar made of a step. */
    public enum Outcome {
        /** A value enters the grammar: the first call on a root type's value, or a static factory call. */
        ROOT,
        /** A transition from the receiver's state matched. */
        RECOGNISED,
        /**
         * The receiver was opaque, and exactly one of its candidate states recognised the call: that state it is. The
         * step records the unrecognised calls it read past ({@link Step#skipped}), since what they did is a guess.
         */
        RESOLVED,
        /**
         * Not recognised, on an opaque value, but declared to return the type of a value the opaque one is nested in (a
         * sub-configuration's method that returns its configurer): the result is that value again, in its state, and the
         * opaque scopes in between close. The step records the unrecognised calls before it since the value went opaque
         * ({@link Step#skipped}); it is one itself.
         */
        RETURNED,
        /** Not recognised: the result stays in the receiver's state (or there is no result). */
        KEPT,
        /** Not recognised: the result is in one of several states, decided by a later call. */
        OPAQUE,
        /** Not recognised: the result is no longer traced. */
        DROPPED,
        /** A helper or customizer nested deeper than the tracer follows: what it does is not traced. */
        CUT,
        /**
         * A traced value is given to code the tracer doesn't follow: passed to a library method
         * ({@code OAuth2AuthorizationServerConfiguration.applyDefaultSecurity(http)}), to an interface method
         * ({@code customizer.customize(http)}), or to any call while held in another value (a lambda capturing it, an
         * object made with it). What that code does with the value is not traced, so its chain is partial in every
         * kind. The step's {@link Step#receiver} is the step whose result the handed value is; {@link Step#args} are the
         * call's.
         */
        HANDED
    }

    /**
     * One step.
     *
     * @param index  its position in the trace
     * @param root   the index of the {@link Outcome#ROOT ROOT} step its value descends from (a root's is its own)
     * @param receiver the index of the step whose result the call was made on: {@code requestMatchers(..)} for the
     *                 {@code hasRole(..)} after it, {@code not()} for a negated rule, the customizing call
     *                 ({@code authorizeHttpRequests(..)}) for the calls on its lambda's parameter, the {@code ROOT}
     *                 step for a call on a value entering the grammar. It follows the value, not the order of the
     *                 calls: {@code r.anyRequest()} on a registry {@code r} points at the call that made {@code r},
     *                 whatever came between. -1 for a {@code ROOT} step
     * @param depth  0 in the traced method, one more for each helper or customizer it was followed into
     * @param states the receiver's state: one, or the candidates of an opaque receiver. For a root, the state entered;
     *               for a resolved call, the state that recognised it
     * @param method the method called; empty for a value entering the grammar
     * @param args   the call's arguments; for a value entering the grammar, the value
     * @param effect  what a recognised or resolved call configures
     * @param skipped for a {@link Outcome#RESOLVED RESOLVED} or {@link Outcome#RETURNED RETURNED} step, the
     *                {@link Outcome#OPAQUE OPAQUE} steps since its value went opaque, in order: the unrecognised calls
     *                the step read past. Each may have been a modifier the grammar doesn't know (a {@code not()} it
     *                doesn't model), so what follows rests on a guess about what they did. Empty for every other step
     * @param erased  where the outcome of an unrecognised call rests on a type nothing bound, so the tracer read its
     *                erasure: {@code T erased to AbstractBuilder}, for the type the call returns, or for the value a
     *                {@link Outcome#RETURNED RETURNED} step returned to. Empty where every type it read was bound from
     *                the generic signatures ({@link dev.crain.bjteprobe.dataflow.StaticType})
     * @param unfixed where the effect holds an argument the code doesn't fix that the grammar's readings read
     *                ({@link Grammar#reads}): a static field that isn't {@code static final}, isn't set to constants by
     *                its class initialiser, or whose array is used other than read ({@code SecurityConfig.ADMIN_PATHS
     *                not fixed: ...}), or a parameter its callers don't fix ({@code p0(paths) not fixed: ...}), with why.
     *                The effect keeps the field read or parameter, a reading of it has no value, and the chain is partial
     *                ({@link #partialChains()}). Empty where every such argument is fixed, or read by nothing
     *                ({@link dev.crain.bjteprobe.dataflow.Arguments})
     * @param called  the method the call names, as compiled: its owner is the static type of the receiver, its
     *                descriptor the parameters it declares. Kept for a call the grammar doesn't recognise, so a
     *                consumer can tell what the call could have done (which library methods can set a chain's request
     *                matcher, say); empty for a {@code ROOT} and a {@code CUT}. A method reference applied to a
     *                customized value ({@code AbstractHttpConfigurer::disable}) names the method it refers to
     * @param followed the arguments of a call the grammar doesn't recognise that the trace followed into (for a grammar
     *                 that {@link Grammar#searchesFunctions searches} them): an application function whose parameter
     *                 the library may give a value of the chain ({@code requiresChannel(c -> ..)}, kept). Its calls are
     *                 this chain's steps, one level deeper, so a consumer needn't treat the argument as code that may
     *                 do anything with the chain. Empty for every other step
     * @param holder   for a {@link Outcome#HANDED HANDED} step at a call, the call's receiver where it holds the handed
     *                 value without being it ({@code m.entrySet()} on a map holding the chain, so a reason can name the
     *                 map, not render the chain as the receiver). Empty for every other step
     */
    public record Step<S extends Enum<S>, E extends Effect>(int index, int root, int receiver, int depth, Outcome outcome, Set<S> states,
            String method, List<Val> args, Optional<E> effect, List<Step<S, E>> skipped, Site site, List<String> erased, List<String> unfixed,
            Optional<MethodRef> called, List<Integer> followed, Optional<Val> holder) {
        /** The {@link #receiver} of a step that has none: a {@link Outcome#ROOT ROOT}. */
        public static final int NO_RECEIVER = -1;

        public Step {
            states = Collections.unmodifiableSet(EnumSet.copyOf(states));
            args = List.copyOf(args);
            skipped = List.copyOf(skipped);
            erased = List.copyOf(erased);
            unfixed = List.copyOf(unfixed);
            followed = List.copyOf(followed);
        }

        /** A step whose call's receiver isn't a holder of what it hands ({@link #holder}). */
        public Step(int index, int root, int receiver, int depth, Outcome outcome, Set<S> states, String method, List<Val> args,
                Optional<E> effect, List<Step<S, E>> skipped, Site site, List<String> erased, List<String> unfixed, Optional<MethodRef> called,
                List<Integer> followed) {
            this(index, root, receiver, depth, outcome, states, method, args, effect, skipped, site, erased, unfixed, called, followed, Optional.empty());
        }

        /** A step that followed none of its arguments ({@link #followed}). */
        public Step(int index, int root, int receiver, int depth, Outcome outcome, Set<S> states, String method, List<Val> args,
                Optional<E> effect, List<Step<S, E>> skipped, Site site, List<String> erased, List<String> unfixed, Optional<MethodRef> called) {
            this(index, root, receiver, depth, outcome, states, method, args, effect, skipped, site, erased, unfixed, called, List.of());
        }

        /** A step that keeps no method called ({@link #called}). */
        public Step(int index, int root, int receiver, int depth, Outcome outcome, Set<S> states, String method, List<Val> args,
                Optional<E> effect, List<Step<S, E>> skipped, Site site, List<String> erased, List<String> unfixed) {
            this(index, root, receiver, depth, outcome, states, method, args, effect, skipped, site, erased, unfixed, Optional.empty());
        }

        /** A step whose effect holds nothing the code doesn't fix. */
        public Step(int index, int root, int receiver, int depth, Outcome outcome, Set<S> states, String method, List<Val> args,
                Optional<E> effect, List<Step<S, E>> skipped, Site site, List<String> erased) {
            this(index, root, receiver, depth, outcome, states, method, args, effect, skipped, site, erased, List.of());
        }

        /** A step whose outcome rests on no erased type, and whose effect holds nothing the code doesn't fix. */
        public Step(int index, int root, int receiver, int depth, Outcome outcome, Set<S> states, String method, List<Val> args,
                Optional<E> effect, List<Step<S, E>> skipped, Site site) {
            this(index, root, receiver, depth, outcome, states, method, args, effect, skipped, site, List.of(), List.of());
        }

        /** Whether the trace stopped following a value here: {@link Outcome#DROPPED}, {@link Outcome#CUT}, {@link Outcome#HANDED}. */
        public boolean lost() {
            return outcome == Outcome.DROPPED || outcome == Outcome.CUT || outcome == Outcome.HANDED;
        }

        public String state() {
            return states.stream().map(Enum::name).collect(Collectors.joining("|"));
        }

        public String renderArgs() {
            return args.stream().map(Val::render).collect(Collectors.joining(", "));
        }

        /** The methods of the {@link #skipped} calls, in order: {@code not, servletPath}. */
        public String renderSkipped() {
            return skipped.stream().map(Step::method).collect(Collectors.joining(", "));
        }

        public String render() {
            String indent = "  ".repeat(depth);
            String result = effect.map(made -> " => " + made.render()).orElse("");
            if (outcome == Outcome.ROOT) {
                return indent + state() + " <- " + (method.isEmpty() ? renderArgs() : method + "(" + renderArgs() + ")") + result;
            }
            String what = switch (outcome) {
                case RECOGNISED, ROOT -> "";
                case RESOLVED -> skipped.isEmpty() ? "resolved" : "resolved past " + renderSkipped();
                case RETURNED -> skipped.isEmpty() ? "returned" : "returned past " + renderSkipped();
                case KEPT -> "kept";
                case OPAQUE -> "opaque";
                case DROPPED -> "dropped";
                case CUT -> "cut";
                case HANDED -> "handed";
            };
            // Where an erased type decided the outcome, it says so: (kept; B erased to AbstractBuilder).
            if (!erased.isEmpty()) {
                what = (what.isEmpty() ? "" : what + "; ") + String.join(", ", erased);
            }
            // Where the effect holds an argument the code doesn't fix: (SecurityConfig.ADMIN_PATHS not fixed: ...).
            if (!unfixed.isEmpty()) {
                what = (what.isEmpty() ? "" : what + "; ") + String.join("; ", unfixed);
            }
            if (outcome == Outcome.HANDED && called.isEmpty() && !args.isEmpty()) {
                // A write into an object the method didn't allocate: HTTP: p1(holder).http = p0(http) (handed).
                String into = args.size() < 2 ? method : method.equals("[]") ? args.getFirst().render() + "[]"
                        : args.getFirst().render() + "." + method.substring(method.lastIndexOf('.') + 1);
                return indent + state() + ": " + into + " = " + args.getLast().render() + " (" + what + ")";
            }
            return indent + state() + "." + method + "(" + renderArgs() + ")" + result + (what.isEmpty() ? "" : " (" + what + ")");
        }
    }

    public boolean isEmpty() {
        return steps.isEmpty();
    }

    /**
     * The effects of recognised and resolved calls, in order. A resolved call's effect rests on what the calls it read
     * past returned ({@link #resolvedPast()}).
     */
    public List<E> effects() {
        return steps.stream().flatMap(step -> step.effect().stream()).toList();
    }

    /**
     * The {@link Outcome#RESOLVED RESOLVED} and {@link Outcome#RETURNED RETURNED} steps, each with the unrecognised calls
     * it read past ({@link Step#skipped}).
     */
    public List<Step<S, E>> resolvedPast() {
        return steps.stream().filter(step -> !step.skipped().isEmpty()).toList();
    }

    /**
     * Where the trace stopped following a value ({@link Outcome#DROPPED DROPPED}, {@link Outcome#CUT CUT}, or
     * {@link Outcome#HANDED HANDED} to code it doesn't follow).
     */
    public List<Step<S, E>> dropped() {
        return steps.stream().filter(Step::lost).toList();
    }

    /**
     * The chains where something may be missing, by the index of their {@link Outcome#ROOT ROOT} step, each with the
     * steps that say why: where the trace stopped following a value ({@link #dropped()}), steps that read past calls
     * the grammar didn't recognise ({@link #resolvedPast()}), whose effects may have been configured and are untraced,
     * where a value was handed to code the tracer doesn't follow ({@link Outcome#HANDED}), and steps whose effect holds
     * an argument the code doesn't fix ({@link Step#unfixed}). A call left opaque that nothing is called on afterwards
     * loses nothing that follows, and doesn't count; nor does a searched function's {@link Outcome#RETURNED RETURNED}
     * step whose result nothing is called on ({@link #unusedReturns}), which a consumer judges on its own. Counting it
     * would make a reactive chain like the {@code webChain} fixture on 3.5 and 4.2 read as partial in every kind but
     * {@code SecurityMatcher}, its rules UNKNOWN [partial].
     */
    public java.util.SortedMap<Integer, List<Step<S, E>>> partialChains() {
        java.util.SortedMap<Integer, List<Step<S, E>>> chains = new java.util.TreeMap<>();
        Set<Integer> unused = new java.util.HashSet<>();
        unusedReturns().forEach(step -> unused.add(step.index()));
        for (Step<S, E> step : steps) {
            boolean readPast = !step.skipped().isEmpty() && !unused.contains(step.index());
            boolean lost = step.lost() || readPast || !step.unfixed().isEmpty();
            if (lost) {
                chains.computeIfAbsent(step.root(), root -> new java.util.ArrayList<>()).add(step);
            }
        }
        return chains;
    }

    /**
     * The {@link Outcome#RETURNED RETURNED} steps of a searched function ({@link Grammar#searchesFunctions}: one of the
     * calls they read past followed a function) whose result nothing is called on afterwards. Nothing that follows
     * rests on the calls they read past, so {@link #partialChains} leaves them out; but the calls themselves may still
     * have done anything, so a consumer that judges unread calls (the security grammars' {@code ReadPast}) asks about
     * them on its own: {@code headers(h -> h.frameOptions(f -> f.disable()))}, whose {@code f.disable()} returns the
     * headers spec to no one.
     */
    public List<Step<S, E>> unusedReturns() {
        Set<Integer> used = new java.util.HashSet<>();
        for (Step<S, E> step : steps) {
            used.add(step.receiver());
        }
        return steps.stream().filter(step -> step.outcome() == Outcome.RETURNED && !step.skipped().isEmpty() && !used.contains(step.index())
                && step.skipped().stream().anyMatch(skipped -> !skipped.followed().isEmpty())).toList();
    }

    /**
     * The traces that are no part of another: a method an outer trace was followed into (a helper it was given the
     * builder to, a customizer it followed, {@link #entered}) has no trace of its own, since its chains are its
     * callers'. A trace is outer when no other trace was followed into its method; the traces of methods an outer trace
     * was followed into are left out. One that only traces left out were followed into (a helper past the nesting bound
     * of its outer caller, or methods that only call each other) keeps its own, so no step is lost. A helper that only
     * passes the builder on to another has no steps of its own, but its trace has the other's, so it is left out too.
     * Whether a Spring bean method calls a helper plays no part: the tracer knows no beans.
     */
    public static <S extends Enum<S>, E extends Effect> List<Trace<S, E>> outermost(List<Trace<S, E>> traces) {
        java.util.Map<MethodRef, Set<MethodRef>> inside = new java.util.HashMap<>();
        Set<MethodRef> covered = new java.util.HashSet<>();
        for (Trace<S, E> trace : traces) {
            inside.put(trace.method(), trace.entered());
            covered.addAll(trace.entered());
        }
        Set<MethodRef> left = new java.util.HashSet<>();
        for (Trace<S, E> trace : traces) {
            if (!covered.contains(trace.method())) {
                left.addAll(inside.get(trace.method()));
            }
        }
        return traces.stream().filter(trace -> !left.contains(trace.method())).toList();
    }

    public String render() {
        StringBuilder out = new StringBuilder(method.render()).append('\n');
        steps.forEach(step -> out.append("  ").append(step.render()).append('\n'));
        return out.toString();
    }
}
