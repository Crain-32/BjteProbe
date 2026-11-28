package dev.crain.bjteprobe.query.syntax;

/**
 * A range of characters in a {@link SourceText}: {@code start} inclusive, {@code end} exclusive. {@link #NONE} is
 * for things that weren't parsed from text, such as a tree built with the Java DSL.
 */
public record Span(int start, int end) {
    public static final Span NONE = new Span(-1, -1);

    public Span {
        if (start > end || (start < 0 && (start != -1 || end != -1))) {
            throw new IllegalArgumentException("Bad span " + start + ".." + end);
        }
    }

    public static Span at(int offset) {
        return new Span(offset, offset);
    }

    public boolean isNone() {
        return start < 0;
    }

    /** From the start of this span to the end of {@code other}. */
    public Span to(Span other) {
        if (isNone()) {
            return other;
        }
        if (other.isNone()) {
            return this;
        }
        return new Span(Math.min(start, other.start), Math.max(end, other.end));
    }
}
