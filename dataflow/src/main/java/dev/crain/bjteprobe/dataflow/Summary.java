package dev.crain.bjteprobe.dataflow;

import dev.crain.bjteprobe.code.MethodRef;
import java.util.List;
import java.util.Optional;

/**
 * A method's effect in terms of its own parameters ({@link Val.Param}, {@link Val.This}): what it returns and the
 * fields it writes on objects its caller can reach. A caller applies it by substituting its own values.
 *
 * <p>{@code gaps} is how complete it is: the calls, in its body or in the summaries it used, that weren't followed
 * and were given something from the caller (a parameter, {@code this}, a static field, or what they lead to). What
 * those did with it isn't in {@code returned} or {@code writes}; with no gaps, the summary is complete.
 *
 * <p>{@code escapes} are the values its caller can reach that it let escape to code that may write into
 * them ({@link Escapes}), each with why, a phrase whose subject is this method: a caller's object or array given here
 * is then not fixed in the caller's heap.
 */
public record Summary(MethodRef method, Optional<Val> returned, List<CallEffect.Write> writes, Flow flow, List<Gap> gaps,
        List<CallEffect.Escape> escapes) {
    public Summary {
        writes = List.copyOf(writes);
        gaps = List.copyOf(gaps);
        escapes = List.copyOf(escapes);
    }

    public boolean complete() {
        return gaps.isEmpty();
    }
}
