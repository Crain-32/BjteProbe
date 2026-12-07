package dev.crain.bjteprobe.dataflow.grammar;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.dataflow.Val;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * A builder DSL as data, typed by its states {@code S} (an enum) and its effects {@code E} (a sealed interface of
 * records). {@code roots}: a call on a value of one of these types that isn't being traced yet starts a trace in that
 * state. Every state declares what happens to a call it has no transition for ({@link Unrecognised}). Version
 * differences live in the {@link Symbol.MethodSym}s, which resolve against the scanned classpath: a method that
 * doesn't exist in this generation simply never matches.
 *
 * <p>A grammar is a value; a module that shows traces as facts may extend it with what it needs there (the spring
 * module's {@code TraceGrammar} declares the attributes of its steps), through {@link #Grammar(Grammar)}.
 */
public class Grammar<S extends Enum<S>, E extends Effect> {
    private final String name;
    private final Class<S> states;
    private final Class<E> effects;
    private final Map<Symbol.TypeSym, S> roots;
    private final List<Transition<S, E>> transitions;
    private final Map<S, Unrecognised<S>> unrecognised;
    private final boolean searchesFunctions;

    private Grammar(String name, Class<S> states, Class<E> effects, Map<Symbol.TypeSym, S> roots, List<Transition<S, E>> transitions,
            Function<S, Unrecognised<S>> policy, boolean searchesFunctions) {
        this.name = name;
        this.searchesFunctions = searchesFunctions;
        this.states = states;
        this.effects = effects;
        this.roots = Collections.unmodifiableMap(new LinkedHashMap<>(roots));
        this.transitions = List.copyOf(transitions);
        EnumMap<S, Unrecognised<S>> policies = new EnumMap<>(states);
        for (S state : states.getEnumConstants()) {
            policies.put(state, policy.apply(state));
        }
        this.unrecognised = Collections.unmodifiableMap(policies);
    }

    /** The same grammar, for a subclass that adds to it. */
    protected Grammar(Grammar<S, E> grammar) {
        this.name = grammar.name;
        this.states = grammar.states;
        this.effects = grammar.effects;
        this.roots = grammar.roots;
        this.transitions = grammar.transitions;
        this.unrecognised = grammar.unrecognised;
        this.searchesFunctions = grammar.searchesFunctions;
    }

    /**
     * A grammar named {@code name}, which queries write as a string ({@code s.grammar == "httpSecurity"}) and as a
     * qualifier ({@code s.*httpSecurity.matcherKind}), so it is a name: a lower-case letter, then letters and digits.
     */
    public static <S extends Enum<S>, E extends Effect> Builder<S, E> builder(String name, Class<S> states, Class<E> effects) {
        if (!name.matches("[a-z][A-Za-z0-9]*")) {
            throw new IllegalArgumentException("A grammar's name is a lower camel case name, as queries write it: not " + name);
        }
        return new Builder<>(name, states, effects);
    }

    /** The name queries write: {@code httpSecurity}. */
    public String name() {
        return name;
    }

    public Class<S> states() {
        return states;
    }

    /** The type of its effects: a sealed interface, whose supertypes say which families of effects it belongs to. */
    public Class<E> effects() {
        return effects;
    }

    /** Root types in declaration order: the first that matches a receiver wins. */
    public Map<Symbol.TypeSym, S> roots() {
        return roots;
    }

    public List<Transition<S, E>> transitions() {
        return transitions;
    }

    /** What {@code state} does with a call it has no transition for. */
    public Unrecognised<S> unrecognised(S state) {
        return unrecognised.get(state);
    }

    /**
     * Whether the tracer follows an application function given to a call this grammar doesn't recognise:
     * {@code requiresChannel(c -> c.anyRequest().requiresSecure())}, which the security grammars keep. Its parameter is
     * what the call would have returned had it taken no function, by the receiver's state's {@link Unrecognised} policy
     * (the receiver's own state where it is the receiver's type, else opaque in a scope nested in the receiver's), so
     * {@code c.and()} returns to the HttpSecurity and what is called on it after is the chain's. The step records the
     * argument as followed ({@link Trace.Step#followed}). A grammar that doesn't leaves such a function alone: its
     * calls aren't traced.
     */
    public boolean searchesFunctions() {
        return searchesFunctions;
    }

    /**
     * What the grammar shows of an effect, compared to tell whether a value the code doesn't fix decides it: the
     * effect itself, so any part it holds does. A module that shows effects through readings (the spring module's
     * attributes) gives what they read, so a part they don't read (a URI variable the template keeps as
     * {@code {id}}) says nothing. See {@link #reads}.
     */
    public Object readings(E effect) {
        return effect;
    }

    /**
     * Whether what the grammar shows of {@code effect} reads {@code part}, a value the code doesn't fix in it (a
     * parameter or static field read left as written), even where the reading has no value whatever the part is: a
     * URL built from it on two branches. Here no; {@link #readings} decides alone.
     */
    public boolean reads(E effect, Val part) {
        return false;
    }

    /** The same grammar with other policies for unrecognised calls; {@code state -> drop()} ends a trace at each. */
    public Grammar<S, E> withUnrecognised(Function<S, Unrecognised<S>> policy) {
        return new Grammar<>(name, states, effects, roots, transitions, policy, searchesFunctions);
    }

    @Override
    public String toString() {
        return name;
    }

    /**
     * Declares a grammar: its roots, its transitions in matching order, and each state's policy for calls it doesn't
     * recognise; {@link #builder} starts one.
     */
    public static final class Builder<S extends Enum<S>, E extends Effect> {
        private final String name;
        private final Class<S> states;
        private final Class<E> effects;
        private final Map<Symbol.TypeSym, S> roots = new LinkedHashMap<>();
        private final List<Transition.Builder<S, E>> transitions = new ArrayList<>();
        private Function<S, Unrecognised<S>> policy;
        private boolean searchesFunctions;

        private Builder(String name, Class<S> states, Class<E> effects) {
            this.name = name;
            this.states = states;
            this.effects = effects;
        }

        public Builder<S, E> root(Symbol.TypeSym type, S state) {
            roots.put(type, state);
            return this;
        }

        /** A transition from {@code state}, completed by the calls on what this returns. Transitions match in order. */
        public Transition.Builder<S, E> from(S state) {
            Transition.Builder<S, E> transition = new Transition.Builder<>(Optional.of(state));
            transitions.add(transition);
            return transition;
        }

        /** A static factory whose result starts a trace in the state given by {@link Transition.Builder#stays}. */
        public Transition.Builder<S, E> factory() {
            Transition.Builder<S, E> transition = new Transition.Builder<S, E>(Optional.<S>empty());
            transitions.add(transition);
            return transition;
        }

        /** Every state's policy for calls it has no transition for, usually a switch over the states. */
        public Builder<S, E> unrecognised(Function<S, Unrecognised<S>> policy) {
            this.policy = policy;
            return this;
        }

        /** The tracer follows application functions given to calls the grammar doesn't recognise ({@link Grammar#searchesFunctions}). */
        public Builder<S, E> searchesFunctions() {
            this.searchesFunctions = true;
            return this;
        }

        public Grammar<S, E> build() {
            if (policy == null) {
                throw new IllegalStateException("Grammar " + name + " must say what each state does with a call it doesn't recognise");
            }
            return new Grammar<>(name, states, effects, roots, transitions.stream().map(Transition.Builder::build).toList(), policy,
                    searchesFunctions);
        }
    }
}
