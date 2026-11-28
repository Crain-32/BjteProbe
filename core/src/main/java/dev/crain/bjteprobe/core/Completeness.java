package dev.crain.bjteprobe.core;

/**
 * How much of the truth a result holds. {@code PARTIAL} means part of it is known to be missing (an opaque call,
 * a depth limit); diagnostics say which part.
 */
public enum Completeness {
    COMPLETE, PARTIAL;

    public Completeness and(Completeness other) {
        return this == COMPLETE && other == COMPLETE ? COMPLETE : PARTIAL;
    }
}
