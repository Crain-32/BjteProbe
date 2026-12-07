package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.TypeName;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What a library method does to values, for methods whose effect matters and whose code isn't worth analysing:
 * collections, Optional, streams, reactive publishers. A model matches calls that name {@link #owner()} or one of its
 * subtypes and one of {@link #names()}; it may still decline a particular call (wrong arity) by returning empty.
 */
public interface MethodModel {
    TypeName owner();

    Set<String> names();

    Optional<CallEffect> apply(Invocation invocation, Context context);

    /** What models may ask of the analysis. */
    interface Context {
        /** The result of calling {@code function} (a lambda or method reference) with {@code args} at {@code site}. */
        Val call(Val function, List<Val> args, Site site);
    }

    /** The body of a model made by {@link #of}: its {@link #apply} for the calls the model matches. */
    @FunctionalInterface
    interface Handler {
        Optional<CallEffect> apply(Invocation invocation, Context context);
    }

    static MethodModel of(String owner, Set<String> names, Handler handler) {
        TypeName type = TypeName.of(owner);
        Set<String> copy = Set.copyOf(names);
        return new MethodModel() {
            @Override
            public TypeName owner() {
                return type;
            }

            @Override
            public Set<String> names() {
                return copy;
            }

            @Override
            public Optional<CallEffect> apply(Invocation invocation, Context context) {
                return handler.apply(invocation, context);
            }

            @Override
            public String toString() {
                return owner + "#" + copy;
            }
        };
    }
}
