package dev.crain.bjteprobe.core;

import java.util.Comparator;

/**
 * Something the engine couldn't do or isn't sure of. Analysis never throws for problems in the scanned code; it
 * records a diagnostic and carries on. {@code code} is a stable identifier such as {@code UNVERIFIED_VERSION}.
 */
public record Diagnostic(String code, Severity severity, String message, Location at) implements Comparable<Diagnostic> {
    private static final Comparator<Diagnostic> ORDER = Comparator.comparing(Diagnostic::code)
            .thenComparing(Diagnostic::at)
            .thenComparing(Diagnostic::message);

    /** How serious a diagnostic is; {@link #render()} writes it first ({@code WARNING LIFT_FAILED: ...}). */
    public enum Severity { INFO, WARNING, ERROR }

    public static Diagnostic info(String code, String message, Location at) {
        return new Diagnostic(code, Severity.INFO, message, at);
    }

    public static Diagnostic warning(String code, String message, Location at) {
        return new Diagnostic(code, Severity.WARNING, message, at);
    }

    public static Diagnostic error(String code, String message, Location at) {
        return new Diagnostic(code, Severity.ERROR, message, at);
    }

    public String render() {
        return severity + " " + code + ": " + message + " @ " + at.render();
    }

    /** As {@code rendering} shows it: the place short where it is short. */
    public String render(Rendering rendering) {
        return severity + " " + code + ": " + message + " @ " + at.render(rendering);
    }

    @Override
    public int compareTo(Diagnostic other) {
        return ORDER.compare(this, other);
    }
}
