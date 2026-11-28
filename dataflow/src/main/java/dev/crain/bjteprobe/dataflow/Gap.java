package dev.crain.bjteprobe.dataflow;

/**
 * A call the analysis didn't follow, so what it did with the values it was given isn't seen: one nothing answers
 * (no model and no summary: library code nothing models, an interface with no implementation here, a recursive
 * call), or one cut at the summary depth. Its result, if used, is a {@link Val.Call} or {@link Val.Cut}; what it
 * stored, and where, is lost.
 */
public record Gap(Kind kind, Invocation invocation) {
    public enum Kind { UNANSWERED, CUT }

    public String render() {
        return kind + " " + invocation.method().owner().simpleName() + "#" + invocation.method().name() + " at " + invocation.site().render();
    }
}
