package dev.crain.bjteprobe.dataflow.grammar;

import dev.crain.bjteprobe.core.Symbol;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

/**
 * From state {@code from}, a call to {@code method} records {@code effect} and puts the call's result in a state:
 * <ul>
 *   <li>{@link Scope#OPEN}: {@code to}, nested in the current scope (so a later {@link Scope#CLOSE} returns here);</li>
 *   <li>{@link Scope#STAY}: {@code to}, in the current scope;</li>
 *   <li>{@link Scope#CLOSE}: the state the current scope was opened from ({@code .and()}, {@code .disable()});</li>
 *   <li>{@link Scope#END}: none; the result has left the DSL ({@code toString()} returns the text).</li>
 * </ul>
 * When {@code customize} names an argument and the call has it, the argument is a function that receives an object in
 * state {@code to} (the lambda DSL): its calls are traced as a nested scope, and the result stays in {@code from}.
 * A transition with no {@code from} is a static factory ({@code HttpClient.newBuilder()}): its result starts a trace in
 * {@code to}.
 */
public record Transition<S extends Enum<S>, E extends Effect>(Optional<S> from, Symbol.MethodSym method, S to, Scope scope,
        Optional<Function<Call, ? extends E>> effect, OptionalInt customize) {
    /** Where a transition puts the call's result, as the list above says. */
    public enum Scope { OPEN, STAY, CLOSE, END }

    public Transition {
        Objects.requireNonNull(method, "a transition needs a method");
        Objects.requireNonNull(to, "a transition needs a target state");
    }

    /** The effect this transition records for {@code call}, if it records one. */
    public Optional<E> effectOf(Call call) {
        return effect.map(make -> make.apply(call));
    }

    /** Builds one transition; {@link Grammar.Builder#from} and {@link Grammar.Builder#factory} start one. */
    public static final class Builder<S extends Enum<S>, E extends Effect> {
        private final Optional<S> from;
        private Symbol.MethodSym method;
        private S to;
        private Scope scope = Scope.STAY;
        private Optional<Function<Call, ? extends E>> effect = Optional.empty();
        private OptionalInt customize = OptionalInt.empty();

        Builder(Optional<S> from) {
            this.from = from;
            this.to = from.orElse(null);
        }

        public Builder<S, E> on(Symbol.MethodSym called) {
            this.method = called;
            return this;
        }

        public Builder<S, E> opens(S state) {
            this.to = state;
            this.scope = Scope.OPEN;
            return this;
        }

        public Builder<S, E> stays(S state) {
            this.to = state;
            this.scope = Scope.STAY;
            return this;
        }

        public Builder<S, E> closes() {
            this.scope = Scope.CLOSE;
            return this;
        }

        public Builder<S, E> ends() {
            this.scope = Scope.END;
            return this;
        }

        /** An effect that needs nothing from the call. */
        public Builder<S, E> effect(E constant) {
            this.effect = Optional.of(call -> constant);
            return this;
        }

        public Builder<S, E> effect(Function<Call, ? extends E> make) {
            this.effect = Optional.of(make);
            return this;
        }

        public Builder<S, E> customizes(int argument) {
            this.customize = OptionalInt.of(argument);
            return this;
        }

        Transition<S, E> build() {
            return new Transition<>(from, method, to, scope, effect, customize);
        }
    }
}
