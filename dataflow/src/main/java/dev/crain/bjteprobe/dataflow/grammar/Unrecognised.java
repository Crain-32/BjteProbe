package dev.crain.bjteprobe.dataflow.grammar;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What a grammar state does with a call it has no transition for: the call's result keeps the state, is dropped, or
 * becomes opaque, or the call's declared return type decides between keeping and another policy ({@link KeepSelf}).
 * Every state declares one ({@link Grammar.Builder#unrecognised}), so a call nobody modelled doesn't end a trace by
 * default. The trace records each such call, with what happened to it ({@link Trace.Outcome}).
 *
 * <p>A call with no result ({@code void}) loses nothing, so it is {@link Trace.Outcome#KEPT KEPT} whatever the
 * policy says. A call on a value that is already opaque stays {@link Trace.Outcome#OPAQUE OPAQUE}: the value has no
 * one state whose policy could apply.
 */
public sealed interface Unrecognised<S extends Enum<S>> {
    /** The result stays in the receiver's state: builders whose other methods return the builder. */
    record Keep<S extends Enum<S>>() implements Unrecognised<S> {
        @Override
        public String render() {
            return "keep";
        }
    }

    /**
     * The result stays in the receiver's state when the called method returns the type it was called on, or one of that
     * type's supertypes; otherwise {@code otherwise} decides. For builders whose unknown methods mostly return the
     * builder, but some return something else: a builder's {@code section()} returns a registry, which must not be
     * read as the builder.
     *
     * <p>The type is bound from the generic signatures ({@link dev.crain.bjteprobe.dataflow.StaticType}): a builder's
     * {@code B} is the builder, the {@code O build()} of a {@code Builder extends AbstractBuilder<Product, Builder>}
     * a Product, and {@code <X> X get(Class<X>)} called with {@code X.class} an X. Only a type variable nothing binds
     * is read as its erasure, and the step says so ({@link Trace.Step#erased}). {@code java.lang.Object} doesn't count
     * as a supertype: it is what an unbounded type variable erases to, so it says nothing about what the call returns.
     */
    record KeepSelf<S extends Enum<S>>(Unrecognised<S> otherwise) implements Unrecognised<S> {
        public KeepSelf {
            if (otherwise instanceof KeepSelf<S>) {
                throw new IllegalArgumentException("keepSelf needs another policy for calls that return something else");
            }
        }

        @Override
        public String render() {
            return "keep-self else " + otherwise.render();
        }
    }

    /** The result is no longer traced; the trace records where ({@link Trace#dropped}). */
    record Drop<S extends Enum<S>>() implements Unrecognised<S> {
        @Override
        public String render() {
            return "drop";
        }
    }

    /**
     * The result is in one of {@code candidates}, not known which. The next call that exactly one candidate recognises
     * decides it ({@link Trace.Outcome#RESOLVED RESOLVED}); a call none of them recognises leaves it opaque. The resolving
     * step lists the calls it read past ({@link Trace.Step#skipped}), since any of them may have been a modifier the
     * grammar doesn't know.
     *
     * <p>Where the result sits, like a transition's {@link Transition.Scope scope}:
     * <ul>
     *   <li>{@code nested}: in a scope of its own inside the receiver's, as after an {@link Transition.Scope#OPEN OPEN}
     *       transition. A {@link Transition.Scope#CLOSE CLOSE} that resolves it ({@code and()}) returns to the
     *       receiver's state. For a builder's unknown method that returns another object (a configurer);</li>
     *   <li>otherwise: in the receiver's scope, as after a {@link Transition.Scope#STAY STAY}. For a state whose unknown
     *       methods return the receiver or a sibling state (a registry's unknown selector returns a rule).</li>
     * </ul>
     */
    record Opaque<S extends Enum<S>>(Set<S> candidates, boolean nested) implements Unrecognised<S> {
        public Opaque {
            if (candidates.isEmpty()) {
                throw new IllegalArgumentException("An opaque state needs at least one candidate");
            }
            candidates = Collections.unmodifiableSet(EnumSet.copyOf(candidates));
        }

        @Override
        public String render() {
            return (nested ? "nested " : "") + "opaque(" + candidates.stream().map(Enum::name).collect(Collectors.joining("|")) + ")";
        }
    }

    String render();

    static <S extends Enum<S>> Unrecognised<S> keep() {
        return new Keep<>();
    }

    /** {@link KeepSelf}: keep when the call returns its receiver's type, else {@code otherwise}. */
    static <S extends Enum<S>> Unrecognised<S> keepSelf(Unrecognised<S> otherwise) {
        return new KeepSelf<>(otherwise);
    }

    static <S extends Enum<S>> Unrecognised<S> drop() {
        return new Drop<>();
    }

    /** {@link Opaque}, in the receiver's scope. */
    @SafeVarargs
    static <S extends Enum<S>> Unrecognised<S> opaque(S first, S... more) {
        EnumSet<S> candidates = EnumSet.of(first);
        for (S state : more) {
            candidates.add(state);
        }
        return new Opaque<>(candidates, false);
    }

    /** {@link Opaque}, in a scope nested in the receiver's: a {@code CLOSE} that resolves it returns to the receiver. */
    @SafeVarargs
    static <S extends Enum<S>> Unrecognised<S> nestedOpaque(S first, S... more) {
        EnumSet<S> candidates = EnumSet.of(first);
        for (S state : more) {
            candidates.add(state);
        }
        return new Opaque<>(candidates, true);
    }
}
