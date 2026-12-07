package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.ir.FieldRef;
import java.util.List;
import java.util.Optional;

/**
 * What a call does, as far as its caller can see: the value it returns (empty for {@code void}, or when unknown), the
 * fields it writes on objects the caller can reach (its receiver, its arguments, what they lead to), and the values it
 * lets escape to code that may write into them ({@link Escape}).
 *
 * <p>{@code partial}: the call may also run code nothing answers (a library class's method no model answers, beside the
 * application overrides whose summaries this effect holds). Library calls fail closed: the caller reads it as both,
 * what the effect says and a call nothing answers (its result may be anything, and what it is given may be written).
 */
public record CallEffect(Optional<Val> result, List<Write> writes, List<Escape> escapes, boolean partial) {
    public CallEffect {
        writes = List.copyOf(writes);
        escapes = List.copyOf(escapes);
    }

    /** An effect that answers for everything the call may run. */
    public CallEffect(Optional<Val> result, List<Write> writes, List<Escape> escapes) {
        this(result, writes, escapes, false);
    }

    public CallEffect(Optional<Val> result, List<Write> writes) {
        this(result, writes, List.of());
    }

    /** A store of {@code value} into {@code field} of {@code base}, in the caller's terms. */
    public record Write(Val base, FieldRef field, Val value) {
    }

    /**
     * A value (in the caller's terms) that the call lets escape where code the analysis doesn't see may write into it,
     * with why, as a phrase whose subject is the method making the call: {@code passes it to Lib#fill(String[]), which
     * may write into it}. What it holds (an array's elements, an object's fields, and what they hold) is then not fixed
     * in the caller's heap.
     */
    public record Escape(Val value, String why) {
    }

    /**
     * A call that has no effect yet: every method it may run is in a recursion cycle being solved and has no summary
     * yet, so, as code that hasn't run, it gives no value and writes nothing this round.
     */
    public static final CallEffect BOTTOM = new CallEffect(Optional.empty(), List.of());

    public static CallEffect returning(Val value) {
        return new CallEffect(Optional.of(value), List.of());
    }

    public static CallEffect writing(List<Write> writes) {
        return new CallEffect(Optional.empty(), writes);
    }
}
