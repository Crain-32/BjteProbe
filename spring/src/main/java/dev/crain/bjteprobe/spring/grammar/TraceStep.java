package dev.crain.bjteprobe.spring.grammar;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Grammar;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A row of the {@code trace} relation: one step of a grammar's trace, keeping its grammar's typed effect {@code E}.
 * Java code reads the typed traces directly ({@link Traces}) or these rows; a row renders as the step does in a trace.
 *
 * <p>The attributes here are the ones every grammar's steps have. Each grammar declares its own as readings of its
 * typed effect ({@link TraceGrammar#attr}), and a parent effect type declares those its grammars share
 * ({@link WebSecurityEffect#MATCHER_KIND}). {@code grammar} tells the rows apart: text narrows a variable with
 * {@code where s.grammar == "httpSecurity"} to read {@code s.matcherKind}, and Java binds it narrowed,
 * {@code TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s")}, a {@code Var<TraceStep<SecurityEffect>>}.
 *
 * @param grammar  the grammar's name: {@code httpSecurity}, {@code serverHttpSecurity}, {@code httpClient},
 *                 {@code authority}, {@code webMvcFn} or {@code webFluxFn}
 * @param method   the method traced: steps followed into helpers and lambdas keep it, so it joins a chain's steps with
 *                 its {@code @Bean} method ({@code b.beanMethod})
 * @param root     where the step's value entered the grammar: its {@code ROOT} step's location. Steps with the same
 *                 root (and grammar) are one chain
 * @param index    the step's position in the trace of the method that was traced
 * @param receiver the {@code index} of the step whose result the call was made on, in the same chain (same
 *                 {@code root}): a {@code requestMatchers} step for the {@code hasRole} after it, the {@code not} step for
 *                 a negated rule, the customizing call for the calls in its lambda, the {@code ROOT} step for a call on
 *                 the value entering the grammar; -1 for a {@code ROOT} step. It follows the value, so it pairs an
 *                 access rule with its matcher where position wouldn't ({@link Trace.Step#receiver})
 * @param depth    0 in that method, one more for each helper or customizer lambda the trace followed into
 * @param outcome  what the grammar made of the call: {@code ROOT}, {@code RECOGNISED}, {@code RESOLVED}, {@code RETURNED},
 *                 {@code KEPT}, {@code OPAQUE}, {@code DROPPED}, {@code CUT} or {@code HANDED} ({@link Trace.Outcome})
 * @param state    the receiver's state ({@code URLS}), or an opaque receiver's candidates ({@code URLS|RULE}); for a
 *                 root, the state entered
 * @param call     the method called; empty for a value entering the grammar
 * @param args     the call's arguments as dataflow renders them; for a value entering the grammar, the value
 * @param effect   what the call configures, typed by the grammar; empty if nothing. The {@code effect} attribute is it
 *                 rendered with its kind ({@code Access(hasRole, ["ADMIN"])}), and {@code kind} its kind
 *                 ({@code Access}); both empty strings without one
 * @param skipped  for a {@code RESOLVED} or {@code RETURNED} step, the unrecognised calls it read past since its value
 *                 went opaque, by method ({@code not, withObjectPostProcessor}): what follows rests on a guess about what
 *                 they did. Empty otherwise
 * @param location where the call is
 * @param subject  the nearest step up the receiver chain that has an effect, past steps that have none ({@code not()},
 *                 {@code hasVariable(..)}, any unrecognised call kept or read past) and past {@link Modifier}s (5.7's
 *                 {@code servletPath(..)}), however many: the step whose effect this one's applies to, so a rule's
 *                 matcher. Empty when the chain reaches its root first. Computed by value, through {@code receiver}, as
 *                 the trace is turned into rows; grammars read it in their attributes ({@link WebSecurityEffect#MATCHER}),
 *                 it isn't one itself. Crossing a modifier means a rule after {@code servletPath(..)} still pairs
 *                 with its {@code mvcMatchers(..)}
 * @param followers the later steps whose {@code subject} this step is, in trace order: a matcher's modifiers, the steps
 *                 with no effect after it ({@code not()}) and its rule. What a matcher's denotation reads that its own
 *                 effect doesn't hold: a modifier's argument, and calls one of them read past, which may have changed the
 *                 matcher. Computed with {@code subject}; not an attribute
 */
public record TraceStep<E extends Effect>(StableId id, String grammar, MethodRef method, Location root, int index, int receiver, int depth,
        String outcome, String state, String call, String args, Optional<E> effect, String skipped, Location location, String text,
        Optional<Subject<E>> subject, List<Follower<E>> followers) {
    /** A step's subject: the {@code index} of the step its effect applies to, and that step's effect. */
    public record Subject<E extends Effect>(int index, E effect) {
    }

    /**
     * A later step whose {@code subject} a step is: its {@code index}, its effect (none for {@code not()}), the calls it
     * read past ({@link TraceStep#skipped}), and where it is.
     */
    public record Follower<E extends Effect>(int index, Optional<E> effect, String skipped, Location location) {
    }

    /**
     * An effect that changes the effect of the step it applies to (its {@code subject}) rather than configuring something
     * of its own: 5.7's {@code mvcMatchers("/reports/**").servletPath("/app")} sets the servlet path of the matchers
     * {@code mvcMatchers} built. The step has the effect, so the trace records it; a step after it pairs past it with
     * what it modifies, as past a step with no effect, and the modified step reads it among its {@code followers}.
     */
    public interface Modifier {
    }

    public TraceStep {
        followers = List.copyOf(followers);
    }

    /** A row with no followers recorded: for tests, and steps read alone. */
    public TraceStep(StableId id, String grammar, MethodRef method, Location root, int index, int receiver, int depth, String outcome,
            String state, String call, String args, Optional<E> effect, String skipped, Location location, String text,
            Optional<Subject<E>> subject) {
        this(id, grammar, method, root, index, receiver, depth, outcome, state, call, args, effect, skipped, location, text, subject, List.of());
    }

    @SuppressWarnings("unchecked")
    public static final EntityType<TraceStep<?>> TYPE = EntityType.of("TraceStep", (Class<TraceStep<?>>) (Class<?>) TraceStep.class,
            TraceStep::text);
    public static final Attr<TraceStep<?>, String> ID = TYPE.attr("id", Prim.STRING, step -> step.id().value());
    public static final Attr<TraceStep<?>, String> GRAMMAR = TYPE.attr("grammar", Prim.STRING, TraceStep::grammar);

    static {
        TYPE.discriminator(GRAMMAR);
    }

    public static final Attr<TraceStep<?>, MethodRef> METHOD = TYPE.attr("method", CodeTypes.METHOD, TraceStep::method);
    public static final Attr<TraceStep<?>, Location> ROOT = TYPE.attr("root", Builtins.LOCATION, TraceStep::root);
    public static final Attr<TraceStep<?>, Long> INDEX = TYPE.attr("index", Prim.INT, step -> (long) step.index());
    public static final Attr<TraceStep<?>, Long> RECEIVER = TYPE.attr("receiver", Prim.INT, step -> (long) step.receiver());
    public static final Attr<TraceStep<?>, Long> DEPTH = TYPE.attr("depth", Prim.INT, step -> (long) step.depth());
    public static final Attr<TraceStep<?>, String> OUTCOME = TYPE.attr("outcome", Prim.STRING, TraceStep::outcome);
    public static final Attr<TraceStep<?>, String> STATE = TYPE.attr("state", Prim.STRING, TraceStep::state);
    public static final Attr<TraceStep<?>, String> CALL = TYPE.attr("call", Prim.STRING, TraceStep::call);
    public static final Attr<TraceStep<?>, String> ARGS = TYPE.attr("args", Prim.STRING, TraceStep::args);
    public static final Attr<TraceStep<?>, String> EFFECT = TYPE.attr("effect", Prim.STRING, TraceStep::renderedEffect);
    public static final Attr<TraceStep<?>, String> KIND = TYPE.attr("kind", Prim.STRING, TraceStep::kind);
    public static final Attr<TraceStep<?>, String> SKIPPED = TYPE.attr("skipped", Prim.STRING, TraceStep::skipped);
    public static final Attr<TraceStep<?>, Location> LOCATION = TYPE.attr("location", Builtins.LOCATION, TraceStep::location);

    /**
     * The rows of {@code trace}, one per step in trace order, each with its {@code subject} and {@code followers}: one
     * pass up the receiver chains, as the trace is turned into rows.
     */
    public static <S extends Enum<S>, E extends Effect> List<TraceStep<E>> rows(Scan scan, Grammar<S, E> grammar, Trace<S, E> trace) {
        List<Trace.Step<S, E>> steps = trace.steps();
        List<Optional<Subject<E>>> subjects = new ArrayList<>(steps.size());
        List<List<Follower<E>>> followers = new ArrayList<>(steps.size());
        for (Trace.Step<S, E> step : steps) {
            Optional<Subject<E>> subject = subject(trace, step);
            subjects.add(subject);
            followers.add(new ArrayList<>());
            // A subject is an earlier step (a receiver comes first), so its list is there already.
            subject.ifPresent(of -> followers.get(of.index()).add(new Follower<>(step.index(), step.effect(), step.renderSkipped(),
                    location(step.site()))));
        }
        List<TraceStep<E>> rows = new ArrayList<>(steps.size());
        for (int at = 0; at < steps.size(); at++) {
            Trace.Step<S, E> step = steps.get(at);
            Trace.Step<S, E> root = steps.get(step.root());
            rows.add(new TraceStep<>(StableId.of(scan, "trace", grammar.name(), trace.method().render(), Integer.toString(step.index())),
                    grammar.name(), trace.method(), location(root.site()), step.index(), step.receiver(), step.depth(), step.outcome().name(),
                    step.state(), step.method(), step.renderArgs(), step.effect(), step.renderSkipped(), location(step.site()),
                    step.render().strip(), subjects.get(at), followers.get(at)));
        }
        return rows;
    }

    /** The nearest step up {@code step}'s receiver chain with an effect that isn't a {@link Modifier}, past those with none. */
    private static <S extends Enum<S>, E extends Effect> Optional<Subject<E>> subject(Trace<S, E> trace, Trace.Step<S, E> step) {
        for (int at = step.receiver(); at != Trace.Step.NO_RECEIVER; at = trace.steps().get(at).receiver()) {
            Optional<E> effect = trace.steps().get(at).effect();
            if (effect.isPresent() && !(effect.get() instanceof Modifier)) {
                return Optional.of(new Subject<>(at, effect.get()));
            }
        }
        return Optional.empty();
    }

    /** The effect rendered with its kind ({@code Access(hasRole, ["ADMIN"])}); empty without one. */
    public String renderedEffect() {
        return effect.map(Effect::render).orElse("");
    }

    /** The effect's kind ({@code Access}); empty without one. */
    public String kind() {
        return effect.map(Effect::kind).orElse("");
    }

    /** A dataflow site as a location: the method, its source line when known, and the bytecode offset. */
    public static Location location(Site site) {
        return Location.code(site.method().owner().binaryName(), site.method().key().render(), site.line(), site.bci());
    }
}
