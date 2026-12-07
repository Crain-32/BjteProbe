package dev.crain.bjteprobe.dataflow;

/**
 * A call the analysis didn't follow, so what it did with the values it was given isn't seen: one nothing answers
 * (no model and no summary: library code nothing models, an interface with no implementation here, a call inside a
 * recursion cycle that didn't settle). Its result, if used, is a {@link Val.Call}; what it stored, and where, is lost.
 */
public record Gap(Kind kind, Invocation invocation) {
    /** Why the call wasn't followed: {@code UNANSWERED}, no model or summary answers it. */
    public enum Kind { UNANSWERED }

    public String render() {
        return kind + " " + invocation.method().owner().simpleName() + "#" + invocation.method().name() + " at " + invocation.site().render();
    }
}
