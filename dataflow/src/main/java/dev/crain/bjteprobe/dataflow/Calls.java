package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.List;
import java.util.Optional;

/**
 * What calls do, when something knows better than "the result of calling it": a method model for a library method,
 * or a summary of an application method. Empty means unknown: the analysis uses {@link Val.Call} and assumes no
 * writes.
 */
public interface Calls {
    Calls UNKNOWN = invocation -> Optional.empty();

    Optional<CallEffect> apply(Invocation invocation);

    /**
     * Whether code given {@code fn} may write into the values it applies it to; by default, yes. {@link Summaries}
     * answers no for a constructor reference ({@code Foo::new}), whatever the constructor does.
     */
    default boolean writesParameters(Val.Fn fn) {
        return true;
    }

    /** Whether a model (not a summary) answers the call: it reads what an array argument holds as it is given. */
    default boolean modelled(Invocation invocation) {
        return false;
    }

    /** What {@code field} holds in an object built by {@code object}'s constructor, if the constructor says. */
    default Optional<Val> field(Val.Obj object, FieldRef field) {
        return Optional.empty();
    }

    /**
     * The values a lambda or method reference captured that its code may write into, whenever it runs: the
     * analysis doesn't know when that is, so what they hold isn't fixed. By default, every one it captured.
     */
    default List<CallEffect.Escape> captured(Val.Fn fn) {
        return fn.captured().stream().map(value -> new CallEffect.Escape(value, "captures it in " + Escapes.signature(fn.impl())
                + ", which may write into it")).toList();
    }
}
